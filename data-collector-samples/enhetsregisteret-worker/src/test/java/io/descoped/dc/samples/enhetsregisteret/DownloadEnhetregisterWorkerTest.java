package io.descoped.dc.samples.enhetsregisteret;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class DownloadEnhetregisterWorkerTest {

    static final DynamicConfiguration configuration = DynamicConfiguration.builder()
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "filesystem")
            .value("data.collector.worker.threads", "20")
            .value("rawdata.topic", "enhetsregister")
            .value("local-temp-folder", "target/avro/temp")
            .value("filesystem.storage-folder", "target/avro/rawdata-store")
            .value("avro-file.max.seconds", "60")
            .value("avro-file.max.bytes", Long.toString(64 * 1024 * 1024)) // 512 MiB
            .value("avro-file.sync.interval", Long.toString(200))
            .value("listing.min-interval-seconds", "0")
            .value("data.collector.http.client.timeout.seconds", "3600")
            .value("data.collector.http.request.timeout.seconds", "3600")
            .environment("DC_")
            .build();

    // the example file, as the server would run it (ExampleSpecifications)
    static final Specification specification = ExampleSpecifications.load("enhetsregisteret-download");

    @Tag("live")
    @Test
    void downloadEnhetregister() {
        Worker worker = Worker.newBuilder()
                .specification(specification)
                .configuration(configuration.asMap())
                .build();
        assertDoesNotThrow(worker::run);
    }
}
