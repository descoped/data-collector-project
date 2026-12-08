package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.api.fetch.FetchInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What a recovery does with an encrypting store: a message of one topic copied to another with the stream's copy is
 * decrypted where it was stored and encrypted again for the topic it goes to, its manifest too, so it reads there.
 * (That a ciphertext moved as its bytes does not read is ContentKeysTest's.)
 */
class EncryptedCopyTest {

    static final byte[] CONTENT = "PAYLOAD".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path secrets;

    ContentStore store() {
        Map<String, String> configuration = new LinkedHashMap<>(EncryptionFailsClosedTest.mounted(secrets,
                EncryptionFailsClosedTest.KEY));
        configuration.put("rawdata.client.provider", "memory");
        return new RawdataClientContentStoreInitializer().initialize(configuration);
    }

    static ContentStreamBuffer written(ContentStore store, String topic) throws InterruptedException {
        FetchInfo fetchInfo = FetchInfo.http(List.of(), null, -1, Map.of(), Map.of(), -1);
        store.bufferDocument(topic, "1", "entry", CONTENT, fetchInfo);
        store.publish(topic, "1");
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            ContentStreamBuffer message = consumer.receive(1, TimeUnit.SECONDS);
            assertNotNull(message);
            return message;
        }
    }

    static Map<String, byte[]> read(ContentStore store, String topic) throws InterruptedException {
        Map<String, byte[]> contents = new LinkedHashMap<>();
        store.read(topic, "1", (position, content) -> {
            contents.put("entry", content.apply("entry"));
            contents.put(MetadataContent.CONTENT_KEY, content.apply(MetadataContent.CONTENT_KEY));
        });
        return contents;
    }

    @Test
    void thatACopyReadsInItsNewTopic() throws Exception {
        try (ContentStore store = store()) {
            ContentStreamBuffer message = written(store, "source");
            ContentStreamProducer producer = store.contentStream().producer("target");
            producer.copy("source", message);
            producer.publish("1");

            Map<String, byte[]> copied = read(store, "target");
            assertArrayEquals(CONTENT, copied.get("entry"));
            String manifest = new String(copied.get(MetadataContent.CONTENT_KEY), StandardCharsets.UTF_8);
            assertTrue(manifest.contains("\"topic\""), manifest);
        }
    }
}
