package io.descoped.dc.collectors.toll;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.executor.Worker;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;

// runs specs/toll-tvinn-test-spec.dc, the text the collector's golden run (TollGoldenRunTest) replays
class TvinnTestWorkerTest {

    @Disabled("Needs Toll's Maskinporten client and the business certificate bundle")
    @Test
    void testCollectTvinn() {
        Worker.newBuilder()
                .configuration(DynamicConfiguration.builder()
                        .value("content.stream.connector", "rawdata")
                        .value("rawdata.client.provider", "memory")
                        .value("data.collector.worker.threads", "25")
                        .value("postgres.driver.host", "localhost")
                        .value("postgres.driver.port", "5432")
                        .value("postgres.driver.user", "rdc")
                        .value("postgres.driver.password", "rdc")
                        .value("postgres.driver.database", "rdc")
                        .value("rawdata.postgres.consumer.prefetch-size", "100")
                        .value("rawdata.postgres.consumer.prefetch-poll-interval-when-empty", "1000")
                        .build()
                        .asMap())
                .buildCertificateFactory(Paths.get("/Volumes/SSB BusinessSSL/certs"))
                .printConfiguration()
                .specification(Specifications.load("toll-tvinn-test"))
                .build()
                .run();
    }
}
