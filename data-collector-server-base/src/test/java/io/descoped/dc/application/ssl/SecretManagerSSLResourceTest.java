package io.descoped.dc.application.ssl;

import io.descoped.config.DynamicConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The bundle is read from the secrets provider in data.collector.sslBundle.secrets.provider, here a directory of
 * secret files (mounted), configured with the data.collector.sslBundle.secrets.* keys.
 */
class SecretManagerSSLResourceTest {

    @TempDir
    Path secrets;

    DynamicConfiguration configuration(String... keyValues) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("data.collector.sslBundle.secrets.provider", "mounted");
        values.put("data.collector.sslBundle.secrets.mounted.directory", secrets.toString());
        values.put("data.collector.sslBundle.name", "a-bundle");
        for (int i = 0; i < keyValues.length; i += 2) {
            values.put(keyValues[i], keyValues[i + 1]);
        }
        return DynamicConfiguration.builder().values(values).build();
    }

    void write(String name, byte[] value) throws IOException {
        Files.write(secrets.resolve(name), value);
    }

    @Test
    void thatAPemBundleIsRead() throws IOException {
        write("certificate", "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n".getBytes(StandardCharsets.UTF_8));
        write("key", "-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----\n".getBytes(StandardCharsets.UTF_8));
        write("passphrase", "pässphrase".getBytes(StandardCharsets.UTF_8));
        write("anchors", "-----BEGIN CERTIFICATE-----\nMIIC\n-----END CERTIFICATE-----\n".getBytes(StandardCharsets.UTF_8));
        try (SecretManagerSSLResource resource = new SecretManagerSSLResource(configuration(
                "data.collector.sslBundle.type", "pem",
                "data.collector.sslBundle.publicCertificate", "certificate",
                "data.collector.sslBundle.privateCertificate", "key",
                "data.collector.sslBundle.passphrase", "passphrase",
                "data.collector.sslBundle.trustCertificates", "anchors"))) {
            assertEquals("a-bundle", resource.bundleName());
            assertEquals("-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n", new String(resource.publicCertificate()));
            assertEquals("-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----\n", new String(resource.privateCertificate()));
            assertEquals("pässphrase", new String(resource.passphrase()));
            assertEquals("-----BEGIN CERTIFICATE-----\nMIIC\n-----END CERTIFICATE-----\n", new String(resource.trustCertificates()));
            assertArrayEquals(new byte[0], resource.archiveCertificate());
        }
    }

    @Test
    void thatAnArchiveBundleIsRead() throws IOException {
        byte[] archive = {0x30, (byte) 0x82, 0x0a, 0x00, (byte) 0xff, 0x0d, 0x0a};
        write("archive", archive);
        write("passphrase", "changeit".getBytes(StandardCharsets.UTF_8));
        try (SecretManagerSSLResource resource = new SecretManagerSSLResource(configuration(
                "data.collector.sslBundle.type", "p12",
                "data.collector.sslBundle.archiveCertificate", "archive",
                "data.collector.sslBundle.passphrase", "passphrase"))) {
            assertArrayEquals(archive, resource.archiveCertificate());
            assertEquals("changeit", new String(resource.passphrase()));
            assertArrayEquals(new char[0], resource.publicCertificate());
            assertArrayEquals(new char[0], resource.trustCertificates(), "no trust anchors configured: cacerts only");
        }
    }

    @Test
    void thatAMissingSecretIsEmpty() {
        try (SecretManagerSSLResource resource = new SecretManagerSSLResource(configuration(
                "data.collector.sslBundle.type", "p12",
                "data.collector.sslBundle.archiveCertificate", "no-such-archive",
                "data.collector.sslBundle.passphrase", "no-such-passphrase"))) {
            assertNull(resource.archiveCertificate());
            assertArrayEquals(new char[0], resource.passphrase());
        }
    }

    @Test
    void thatMissingTrustCertificatesAreRefused() {
        try (SecretManagerSSLResource resource = new SecretManagerSSLResource(configuration(
                "data.collector.sslBundle.type", "pem",
                "data.collector.sslBundle.trustCertificates", "no-such-anchors"))) {
            IllegalStateException e = assertThrows(IllegalStateException.class, resource::trustCertificates);
            assertEquals("The secret named by data.collector.sslBundle.trustCertificates is missing or empty", e.getMessage());
        }
    }

    @Test
    void thatABundleWithoutAProviderIsRefused() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .values(Map.of("data.collector.sslBundle.name", "a-bundle"))
                .build();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SecretManagerSSLResource(configuration));
        assertEquals("The certificate bundle has no secrets provider: data.collector.sslBundle.secrets.provider is not set", e.getMessage());
    }

    @Test
    void thatABundleWithAnUnknownProviderIsRefusedWithTheSettingsName() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .values(Map.of("data.collector.sslBundle.name", "a-bundle",
                        "data.collector.sslBundle.secrets.provider", "no-such-provider"))
                .build();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SecretManagerSSLResource(configuration));
        assertEquals("The certificate bundle's secrets provider cannot be made: no secrets provider has the name in "
                + "data.collector.sslBundle.secrets.provider", e.getMessage());
        assertNull(e.getCause(), "the provider's own message is not carried");
    }

    @Test
    void thatOnlyTheSecretsKeysArePassedToTheProvider() {
        assertEquals(Map.of("secrets.provider", "google-secret-manager", "secrets.project-id", "a-project"),
                SecretManagerSSLResource.secretsConfiguration(Map.of(
                        "data.collector.sslBundle.secrets.provider", "google-secret-manager",
                        "data.collector.sslBundle.secrets.project-id", "a-project",
                        "data.collector.sslBundle.passphrase", "passphrase",
                        "secrets.provider", "safe-configuration")));
    }
}
