package io.descoped.dc.samples.ske.freg;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.ssl.SecretManagerSSLResource;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;

// runs examples/specs/ske-freg-brsv-bulk-uttrekk-spec.dc, the text core's golden run (FregGoldenRunTest) replays
class FregBrsvKomplettUttrekkTest {

    @Disabled("Needs SKE's production certificate bundle (ske-prod-certs) and Google Secret Manager or the business certificate volume, and Maskinporten")
    @Test
    void fregUttrekkBatch() {
        Worker.newBuilder()
                .configuration(DynamicConfiguration.builder()
                        .classpath("application-override.properties") // gitignored
                        .value("data.collector.worker.threads", "20")
                        .value("content.stream.connector", "rawdata")
                        .value("rawdata.client.provider", "filesystem")
                        .value("filesystem.storage-folder", "target/avro/rawdata-store")
                        .value("local-temp-folder", "target/avro/temp")
                        .value("avro-file.max.seconds", "60")
                        .value("avro-file.max.bytes", "67108864")
                        .value("avro-file.sync.interval", "20")
                        .value("listing.min-interval-seconds", "0")
                        .value("gcs.bucket-name", "")
                        .value("gcs.listing.min-interval-seconds", "30")
                        .value("gcs.service-account.key-file", "")
                        .environment("DC_")
                        .build()
                        .asMap())
                .buildCertificateFactory(Paths.get("/Volumes/SSB BusinessSSL/certs"))
                .printConfiguration()
                .specification(ExampleSpecifications.load("ske-freg-brsv-bulk-uttrekk"))
                .stopAtNumberOfIterations(25000)
                .build()
                .run();
    }

    @Disabled("Needs SKE's production certificate bundle (ske-prod-certs) and Google Secret Manager or the business certificate volume, and Maskinporten")
    @Test
    void fregUttrekkBatchWithSecretManager() {
        DynamicConfiguration securityConfiguration = DynamicConfiguration.builder()
                .classpath("application-override.properties")
                .build();

        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.worker.threads", "20")
                .value("content.stream.connector", "rawdata")
                .value("rawdata.client.provider", "filesystem")
                .value("filesystem.storage-folder", "target/avro/rawdata-store")
                .value("local-temp-folder", "target/avro/temp")
                .value("avro-file.max.seconds", "60")
                .value("avro-file.max.bytes", "67108864")
                .value("avro-file.sync.interval", "20")
                .value("listing.min-interval-seconds", "0")
                .value("gcs.bucket-name", "")
                .value("gcs.listing.min-interval-seconds", "30")
                .value("gcs.service-account.key-file", "")
                .value("data.collector.sslBundle.provider", "google-secret-manager")
                .value("data.collector.sslBundle.gcp.projectId", "descoped-team")
                .value("data.collector.sslBundle.gcp.serviceAccountKeyPath", GoogleSecretManagerIntegrationTest.getServiceAccountFile(securityConfiguration))
                .value("data.collector.sslBundle.type", "p12")
                .value("data.collector.sslBundle.name", "ske-prod-certs")
                .value("data.collector.sslBundle.archiveCertificate", "ssb-prod-p12-certificate")
                .value("data.collector.sslBundle.passphrase", "ssb-prod-p12-passphrase")
                .value("rawdata.encryption.provider", "google-secret-manager")
                .value("rawdata.encryption.gcp.serviceAccountKeyPath", GoogleSecretManagerIntegrationTest.getServiceAccountFile(securityConfiguration))
                .value("rawdata.encryption.gcp.projectId", "descoped-team")
                .value("rawdata.encryption.key", "rawdata-prod-freg-encryption-key")
                .value("rawdata.encryption.salt", "rawdata-prod-freg-encryption-salt")
                .environment("DC_")
                .build();

        Worker.newBuilder()
                .configuration(configuration.asMap())
                .useBusinessSSLResourceSupplier(() -> new SecretManagerSSLResource(configuration))
                .printConfiguration()
                .specification(ExampleSpecifications.load("ske-freg-brsv-bulk-uttrekk"))
                .stopAtNumberOfIterations(25000)
                .build()
                .run();
    }
}
