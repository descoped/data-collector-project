package io.descoped.dc.samples.ske.sirius;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;

// https://skatteetaten.github.io/datasamarbeid-api-dokumentasjon/reference_skattemelding
// runs examples/specs/ske-sirius-person-spec.dc (its default event, utkast), the text core's golden run (SiriusGoldenRunTest) replays
class SiriusWorkerTest {

    @Disabled("Needs the test certificate bundle from the business certificate volume")
    @Test
    void thatWorkerCollectSiriusData() {
//        Path scanDirectory = CommonUtils.currentPath().resolve("certs");
        Path scanDirectory = Paths.get("/Volumes/SSB BusinessSSL/certs");

        Worker.newBuilder()
                .configuration(DynamicConfiguration.builder()
                        .value("content.stream.connector", "rawdata")
//                        .value("content.stream.connector", "discarding")
                        .value("rawdata.client.provider", "memory")
                        .value("data.collector.worker.threads", "20")
                        .value("local-temp-folder", "target/_tmp_avro_")
                        .value("avro-file.max.seconds", "86400")
                        .value("avro-file.max.bytes", "67108864")
                        .value("avro-file.sync.interval", "524288")
                        .value("gcs.bucket-name", "")
                        .value("gcs.listing.min-interval-seconds", "30")
                        .value("gcs.service-account.key-file", "")
                        .value("postgres.driver.host", "localhost")
                        .value("postgres.driver.port", "5432")
                        .value("postgres.driver.user", "rdc")
                        .value("postgres.driver.password", "rdc")
                        .value("postgres.driver.database", "rdc")
                        .value("rawdata.postgres.consumer.prefetch-size", "100")
                        .value("rawdata.postgres.consumer.prefetch-poll-interval-when-empty", "1000")
                        .environment("DC_")
                        .build()
                        .asMap())
                .buildCertificateFactory(scanDirectory)
                //.stopAtNumberOfIterations(5)
                .printConfiguration()
                .specification(ExampleSpecifications.load("ske-sirius-person"))
                .build()
                .run();
    }
}
