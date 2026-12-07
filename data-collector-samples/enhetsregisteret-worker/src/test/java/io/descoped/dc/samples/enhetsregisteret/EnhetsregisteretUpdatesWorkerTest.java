package io.descoped.dc.samples.enhetsregisteret;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.rawdata.api.RawdataClientInitializer;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/*
 * /https://data.brreg.no/enhetsregisteret/api/docs/index.html
 * https://www.brreg.no/produkter-og-tjenester/apne-data/beskrivelse-av-tjenesten-data-fra-enhetsregisteret/
 * https://data.brreg.no/enhetsregisteret/api/docs/index.html
 */
class EnhetsregisteretUpdatesWorkerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static final DynamicConfiguration configuration = DynamicConfiguration.builder()
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "filesystem")
            .value("data.collector.worker.threads", "20")
            .value("rawdata.topic", "enhetsregister-update")
            .value("local-temp-folder", "target/avro/temp")
            .value("filesystem.storage-folder", "target/avro/rawdata-store")
            .value("avro-file.max.seconds", "60")
            .value("avro-file.max.bytes", Long.toString(512 * 1024 * 1024)) // 512 MiB
            .value("avro-file.sync.interval", Long.toString(200))
            .value("listing.min-interval-seconds", "0")
            .environment("DC_")
            .build();

    // the example file, as the server would run it (ExampleSpecifications)
    static final Specification specification = ExampleSpecifications.load("enhetsregisteret-updates");

    @Tag("live")
    @Test
    void thatWorkerCollectEnhetsregisteret() {
        Worker worker = Worker.newBuilder()
                .configuration(configuration.asMap())
                .stopAtNumberOfIterations(500)
                .printConfiguration()
                .specification(specification)
                .build();
        assertDoesNotThrow(worker::run);
    }

    @Disabled("Reads the local store that thatWorkerCollectEnhetsregisteret writes; run it by hand after that test")
    @Test
    void consumeLocalRawdataStore() throws Exception {
        int pos = 0;
        Function<byte[], String> toJson = bytes -> {
            try {
                return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(JSON.readValue(new String(bytes), ObjectNode.class));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
        var dashLine = IntStream.range(0, 80).mapToObj(i -> "-").reduce("", String::concat);

        try (var client = ProviderConfigurator.configure(RawdataClientInitializer.class, configuration.find("rawdata.client.provider").orElse(null), configuration.asMap())) {
            try (var consumer = client.consumer(configuration.find("rawdata.topic").orElse(null))) {
                RawdataMessage message;
                while ((message = consumer.receive(1, TimeUnit.SECONDS)) != null) { //  && pos++ < 500
                    pos++;
                    var buf = new StringBuffer();
                    buf.append(dashLine).append("\n");
                    buf.append("position: ").append(message.position()).append("\n");
                    buf.append("feed-element:\n").append(toJson.apply(message.get("entry"))).append("\n");
                    buf.append("enhet-document (see feed-element -> href):\n").append(toJson.apply(message.get("event"))).append("\n");
                    System.out.print(buf);
                }
            }
        }
        System.out.println("Pos count: " + pos);
    }
}
