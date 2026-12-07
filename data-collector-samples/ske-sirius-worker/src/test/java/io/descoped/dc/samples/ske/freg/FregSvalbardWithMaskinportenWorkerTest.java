package io.descoped.dc.samples.ske.freg;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

// https://skatteetaten.github.io/folkeregisteret-api-dokumentasjon/oppslag/
// runs examples/specs/ske-freg-brsv-konsument-test-spec.dc, the text core's golden run (FregGoldenRunTest) replays
class FregSvalbardWithMaskinportenWorkerTest {

    @Disabled("Needs SKE's Maskinporten client and the business certificate volume")
    @Test
    void thatWorkerCollectFregData() {
        Path scanDirectory = CommonUtils.currentPath().resolve("certs");
        assertTrue(scanDirectory.toFile().exists());
        Worker.newBuilder()
                .configuration(DynamicConfiguration.builder()
                        .classpath("application-override.properties") // gitignored
                        .value("content.stream.connector", "rawdata")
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
//                .buildCertificateFactory(Paths.get("/Volumes/SSB BusinessSSL/certs"))
                .buildCertificateFactory(scanDirectory)
                //.stopAtNumberOfIterations(5)
                .printConfiguration()
                .specification(ExampleSpecifications.load("ske-freg-brsv-konsument-test"))
                .build()
                .run();
    }

}
