package io.descoped.dc.samples.altinn3.test;

import com.fasterxml.jackson.databind.node.ArrayNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.application.ssl.SecretManagerSSLResource;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.function.Supplier;

// runs examples/specs/altinn3-test-spec.dc, the text core's golden run (AltinnGoldenRunTest) replays
class AltinnStagingWorkerTest {

    static final Logger LOG = LoggerFactory.getLogger(AltinnStagingWorkerTest.class);

    static final DynamicConfiguration.Builder securityConfiguration = DynamicConfiguration.builder()
            .classpath("application-override.properties");

    static final Supplier<DynamicConfiguration.Builder> configurationBuilder = () -> DynamicConfiguration.builder()
            .classpath("application-override.properties") // gitignored
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "filesystem")

            .value("data.collector.worker.threads", "20")
            .value("data.collector.rawdata.dump.enabled", "true")
            .value("data.collector.rawdata.dump.location", "")
            .value("data.collector.rawdata.dump.topic", "altinn-test")

            .value("local-temp-folder", "target/avro/temp")
            .value("filesystem.storage-folder", "target/avro/rawdata-store")
            .value("avro-file.max.seconds", "60")
            .value("avro-file.max.bytes", Long.toString(64 * 1024 * 1024)) // 512 MiB
            .value("avro-file.sync.interval", Long.toString(200))
            .value("listing.min-interval-seconds", "0")

            .value("data.collector.sslBundle.provider", "google-secret-manager")
            .value("data.collector.sslBundle.gcp.projectId", "descoped-team")
            .value("data.collector.sslBundle.gcp.serviceAccountKeyPath", getServiceAccountFile(securityConfiguration.build()))
            .value("data.collector.sslBundle.type", "p12")
            .value("data.collector.sslBundle.name", "ssb-test-certs")
            .value("data.collector.sslBundle.archiveCertificate", "ssb-test-p12-certificate")
            .value("data.collector.sslBundle.passphrase", "ssb-test-p12-passphrase")

//            .value("rawdata.encryption.provider", "google-secret-manager")
//            .value("rawdata.encryption.gcp.serviceAccountKeyPath", getServiceAccountFile(securityConfiguration.build()))
//            .value("rawdata.encryption.gcp.projectId", "descoped-team")
//            .value("rawdata.encryption.key", "rawdata-staging-altinn3-encryption-key")
//            .value("rawdata.encryption.salt", "rawdata-staging-altinn3-encryption-salt")
            ;

    @Disabled("Needs Maskinporten credentials for Altinn 3 (tt02), the business certificate bundle and Google Secret Manager")
    @Test
    void collect() {
        DynamicConfiguration configuration = configurationBuilder.get().build();
        Worker.newBuilder()
                .configuration(configuration.asMap())
                .specification(ExampleSpecifications.load("altinn3-test"))
                .useBusinessSSLResourceSupplier(() -> new SecretManagerSSLResource(configuration))
                .build()
                .run();
    }

    @Disabled("Needs Maskinporten credentials for Altinn 3 (tt02), the business certificate bundle and Google Secret Manager")
    @Test
    void collectAndWriteToOutput() throws InterruptedException {
        DynamicConfiguration configuration = configurationBuilder.get().build();
        TestServer testServer = TestServer.create(configuration);
        TestClient testClient = TestClient.create(testServer);
        testServer.start();
        testClient.put("/tasks", ExampleSpecifications.text("altinn3-test"));
        while (true) {
            ResponseHelper<String> response = testClient.get("/tasks");
            ArrayNode list = JsonParser.createJsonParser().fromJson(response.body(), ArrayNode.class);
            if (list.size() > 0) {
                Thread.sleep(250);
                continue;
            }
            break;
        }
        Thread.sleep(1000);
        testServer.stop();
    }

    static String getServiceAccountFile(DynamicConfiguration configuration) {
        String path = configuration.find("gcp.service-account.file").orElse(null);
        if (path == null || !Files.isReadable(Paths.get(path))) {
            throw new RuntimeException("Missing 'application-override.properties'-file with required property 'gcp.service-account.file'");
        }
        return path;
    }

}
