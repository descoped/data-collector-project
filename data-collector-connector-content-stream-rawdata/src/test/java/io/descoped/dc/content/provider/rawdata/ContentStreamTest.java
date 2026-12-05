package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.CorrelationIds;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.http.Headers;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.RawdataClientInitializer;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentStreamTest {

    @Test
    void thatContentStoreInitializer(@TempDir Path secrets) {
        Map<String, String> configuration = new LinkedHashMap<>(EncryptionFailsClosedTest.mounted(secrets, "password", "salt"));
        configuration.put("rawdata.client.provider", "memory");
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration);
        assertNotNull(contentStore);
        HttpRequestInfo httpRequestInfo = new HttpRequestInfo(CorrelationIds.create(), null, -1, new Headers(), new Headers(), -1);
        contentStore.bufferDocument("topic", "1", "entry", "PAYLOAD".getBytes(), httpRequestInfo);
        assertEquals(1, contentStore.contentKeys("topic", "1").size());
        contentStore.publish("topic", "1");
    }

    // content buffered and not published is dropped, so a later publish of the position carries only its own (#72)
    @Test
    void thatDiscardedContentIsNeverPublished() throws Exception {
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", Map.of(
                "rawdata.client.provider", "memory"));
        HttpRequestInfo httpRequestInfo = new HttpRequestInfo(CorrelationIds.create(), null, -1, new Headers(), new Headers(), -1);
        contentStore.bufferDocument("topic", "1", "stale", "STALE".getBytes(StandardCharsets.UTF_8), httpRequestInfo);
        contentStore.bufferDocument("topic", "2", "stale", "STALE".getBytes(StandardCharsets.UTF_8), httpRequestInfo);
        contentStore.bufferDocument("other", "1", "kept", "KEPT".getBytes(StandardCharsets.UTF_8), httpRequestInfo);

        contentStore.discard("topic", "2");
        assertEquals(Set.of(), contentStore.contentKeys("topic", "2"));
        assertEquals(1, contentStore.contentKeys("topic", "1").size());

        contentStore.discard("topic");
        assertEquals(Set.of(), contentStore.contentKeys("topic", "1"));
        assertEquals(1, contentStore.contentKeys("other", "1").size());

        contentStore.bufferDocument("topic", "1", "entry", "FRESH".getBytes(StandardCharsets.UTF_8), httpRequestInfo);
        contentStore.publish("topic", "1");
        ContentStreamBuffer message = contentStore.contentStream().consumer("topic").receive(1, TimeUnit.SECONDS);
        assertNotNull(message);
        assertEquals(Set.of("entry", "manifest.json"), message.keys());
        assertEquals("FRESH", new String(message.get("entry"), StandardCharsets.UTF_8));
        contentStore.close();
    }

    @Test
    void thatRawdataClientProducesContent() {
        RawdataClient client = ProviderConfigurator.configure(RawdataClientInitializer.class, "memory", Map.of());
        ContentStream contentStream = new RawdataClientContentStream(client);
        ContentStreamProducer producer = contentStream.producer("ns");

        ContentStreamBuffer.Builder builder = producer.builder();
        builder.position("1")
                .buffer("a", new byte[7], null)
                .buffer("b", new byte[5], null);

        producer.produce(builder);

        producer.publish("1");

        RawdataMessage message = client.lastMessage("ns");
        assertEquals("1", message.position());
        assertEquals(Set.of("a", "b", "manifest.json"), message.data().keySet());
    }

    static void consumeMessages(ContentStream client) {
        try (ContentStreamConsumer consumer = client.consumer("my-rawdata-stream")) {
            for (; ; ) {
                ContentStreamBuffer message = consumer.receive(30, TimeUnit.SECONDS);
                if (message != null) {
                    System.out.printf("Consumed message with id: %s%n", message.id());
                    if (message.position().equals("582AACB30")) {
                        return;
                    }
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static void produceMessages(ContentStream client) throws Exception {
        try (ContentStreamProducer producer = client.producer("my-rawdata-stream")) {
            producer.publishBuilders(producer.builder().position("4BA210EC2")
                    .put("the-payload", "Hello 1".getBytes(StandardCharsets.UTF_8)));
            producer.publishBuilders(producer.builder().position("B827B4CCE")
                    .put("the-payload", "Hello 2".getBytes(StandardCharsets.UTF_8))
                    .put("metadata", ("created-time " + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8)));
            producer.publishBuilders(producer.builder().position("582AACB30")
                    .put("the-payload", "Hello 3".getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void contentStreamConsumer() throws Exception {
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory"
        );
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, configuration.get("content.stream.connector"), configuration);
        ContentStream contentStream = contentStore.contentStream();

        Thread consumerThread = new Thread(() -> consumeMessages(contentStream));
        consumerThread.start();

        produceMessages(contentStream);

        consumerThread.join();

        assertEquals("582AACB30", contentStream.lastPosition("my-rawdata-stream"));
    }

    // a publish that holds more than the client's publish limit goes in as many calls as it needs, in order: ten
    // positions of about 300 bytes each against a limit of 1000 bytes. One message the limit cannot hold is refused.
    @Test
    void thatAPublishOverThePublishLimitIsSplit() throws Exception {
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", Map.of(
                "rawdata.client.provider", "memory",
                "rawdata.limits.max-position-bytes", "100",
                "rawdata.limits.max-publish-bytes", "1000"));
        try {
            HttpRequestInfo httpRequestInfo = new HttpRequestInfo(CorrelationIds.create(), null, -1, new Headers(), new Headers(), -1);
            List<String> positions = new ArrayList<>();
            for (int position = 1; position <= 10; position++) {
                positions.add(String.valueOf(position));
                contentStore.bufferDocument("topic", String.valueOf(position), "entry", new byte[200], httpRequestInfo);
            }
            contentStore.publish("topic", positions.toArray(new String[0]));

            List<String> published = new ArrayList<>();
            ContentStreamConsumer consumer = contentStore.contentStream().consumer("topic");
            ContentStreamBuffer message;
            while ((message = consumer.receive(300, TimeUnit.MILLISECONDS)) != null) {
                published.add(message.position());
            }
            assertEquals(positions, published);

            contentStore.bufferDocument("topic", "11", "entry", new byte[1000], httpRequestInfo);
            assertThrows(IllegalArgumentException.class, () -> contentStore.publish("topic", "11"));
        } finally {
            contentStore.close();
        }
    }
}
