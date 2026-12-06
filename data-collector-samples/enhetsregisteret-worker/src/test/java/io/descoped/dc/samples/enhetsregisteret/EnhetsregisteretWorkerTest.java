package io.descoped.dc.samples.enhetsregisteret;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.RawdataClientInitializer;
import io.descoped.rawdata.api.RawdataConsumer;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

//https://data.brreg.no/enhetsregisteret/api/docs/index.html
class EnhetsregisteretWorkerTest {

    static final DynamicConfiguration configuration = DynamicConfiguration.builder()
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "filesystem")
            .value("data.collector.worker.threads", "20")
            .value("rawdata.topic", "enhetsregister")
            .value("local-temp-folder", "target/avro/temp")
            .value("filesystem.storage-folder", "target/avro/rawdata-store")
            .value("avro-file.max.seconds", "60")
            .value("avro-file.max.bytes", Long.toString(512 * 1024 * 1024)) // 512 MiB
            .value("avro-file.sync.interval", Long.toString(200))
            .value("listing.min-interval-seconds", "0")
            .environment("DC_")
            .build();

    // the example file, as the server would run it (ExampleSpecifications)
    static final Specification specification = ExampleSpecifications.load("enhetsregisteret-test");

    @Tag("live")
    @Test
    void thatWorkerCollectEnhetsregisteret() {
        Worker worker = Worker.newBuilder()
                .configuration(configuration.asMap())
                .stopAtNumberOfIterations(5)
                .printConfiguration()
                .specification(specification)
                .build();
        assertDoesNotThrow(worker::run);
    }

    @Disabled("Reads the local store that thatWorkerCollectEnhetsregisteret writes; run it by hand after that test")
    @Test
    void consumeLocalRawdataStore() {
        try (RawdataClient client = ProviderConfigurator.configure(RawdataClientInitializer.class, configuration.find("rawdata.client.provider").orElse(null), configuration.asMap())) {
            try (RawdataConsumer consumer = client.consumer(configuration.find("rawdata.topic").orElse(null))) {
                RawdataMessage message;
                while ((message = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                    System.out.printf("position: %s%n--> %s%n", message.position(), new String(message.get("enhet")));
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
