package io.descoped.dc.core.certificate;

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
 * The bundle is read from the secrets provider in data.collector.ssl-bundle.secrets.provider, here a directory of
 * secret files (mounted), configured with the data.collector.ssl-bundle.secrets.* keys.
 */
class SecretManagerSSLResourceTest {

    @TempDir
    Path secrets;

    Map<String, String> configuration(String... keyValues) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("data.collector.ssl-bundle.secrets.provider", "mounted");
        values.put("data.collector.ssl-bundle.secrets.mounted.directory", secrets.toString());
        values.put("data.collector.ssl-bundle.name", "a-bundle");
        for (int i = 0; i < keyValues.length; i += 2) {
            values.put(keyValues[i], keyValues[i + 1]);
        }
        return values;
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
                "data.collector.ssl-bundle.public-certificate", "certificate",
                "data.collector.ssl-bundle.private-certificate", "key",
                "data.collector.ssl-bundle.passphrase", "passphrase",
                "data.collector.ssl-bundle.trust-certificates", "anchors"))) {
            assertEquals("a-bundle", resource.bundleName());
            assertEquals("-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n", new String(resource.publicCertificate()));
            assertEquals("-----BEGIN PRIVATE KEY-----\nMIIE\n-----END PRIVATE KEY-----\n", new String(resource.privateCertificate()));
            assertEquals("pässphrase", new String(resource.passphrase()));
            assertEquals("-----BEGIN CERTIFICATE-----\nMIIC\n-----END CERTIFICATE-----\n", new String(resource.trustCertificates()));
        }
    }

    @Test
    void thatAMissingSecretIsEmpty() {
        try (SecretManagerSSLResource resource = new SecretManagerSSLResource(configuration(
                "data.collector.ssl-bundle.private-certificate", "no-such-key",
                "data.collector.ssl-bundle.passphrase", "no-such-passphrase"))) {
            assertArrayEquals(new char[0], resource.privateCertificate());
            assertArrayEquals(new char[0], resource.passphrase());
            assertArrayEquals(new char[0], resource.trustCertificates(), "no trust anchors configured: cacerts only");
        }
    }

    @Test
    void thatMissingTrustCertificatesAreRefused() {
        try (SecretManagerSSLResource resource = new SecretManagerSSLResource(configuration(
                "data.collector.ssl-bundle.trust-certificates", "no-such-anchors"))) {
            IllegalStateException e = assertThrows(IllegalStateException.class, resource::trustCertificates);
            assertEquals("The secret named by data.collector.ssl-bundle.trust-certificates is missing or empty", e.getMessage());
        }
    }

    @Test
    void thatABundleWithoutAProviderIsRefused() {
        Map<String, String> configuration = Map.of("data.collector.ssl-bundle.name", "a-bundle");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SecretManagerSSLResource(configuration));
        assertEquals("The certificate bundle has no secrets provider: data.collector.ssl-bundle.secrets.provider is not set", e.getMessage());
    }

    @Test
    void thatABundleWithAnUnknownProviderIsRefusedWithTheSettingsName() {
        Map<String, String> configuration = Map.of("data.collector.ssl-bundle.name", "a-bundle",
                "data.collector.ssl-bundle.secrets.provider", "no-such-provider");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SecretManagerSSLResource(configuration));
        assertEquals("The certificate bundle's secrets provider cannot be made: no secrets provider has the name set in"
                + " data.collector.ssl-bundle.secrets.provider", e.getMessage());
        assertNull(e.getCause(), "the provider's own message is not carried");
    }

    @Test
    void thatOnlyTheSecretsKeysArePassedToTheProvider() {
        assertEquals(Map.of("secrets.provider", "google-secret-manager", "secrets.project-id", "a-project"),
                SecretManagerSSLResource.secretsConfiguration(Map.of(
                        "data.collector.ssl-bundle.secrets.provider", "google-secret-manager",
                        "data.collector.ssl-bundle.secrets.project-id", "a-project",
                        "data.collector.ssl-bundle.passphrase", "passphrase",
                        "secrets.provider", "safe-configuration")));
    }
}
