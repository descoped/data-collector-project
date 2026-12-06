package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.CorrelationIds;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.http.Headers;
import io.descoped.encryption.client.Algorithm;
import io.descoped.encryption.client.EncryptionClient;
import io.descoped.rawdata.api.RawdataClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Once any rawdata.encryption.* key is set, the store is created with encryption or not at all: content is never
 * written in clear instead. The key and the salt come from a secrets provider, here a directory of secret files
 * (mounted) or a secrets file (safe-configuration), in guarded memory, as in production.
 */
class EncryptionFailsClosedTest {

    @TempDir
    Path secrets;

    /**
     * Writes the key and the salt as the files {@code key} and {@code salt} in the directory, without a line break,
     * and gives the encryption settings that read them with the {@code mounted} provider.
     */
    static Map<String, String> mounted(Path directory, String key, String salt) {
        try {
            Files.writeString(directory.resolve("key"), key, StandardCharsets.UTF_8);
            Files.writeString(directory.resolve("salt"), salt, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.of(
                "rawdata.encryption.secrets.provider", "mounted",
                "rawdata.encryption.secrets.mounted.directory", directory.toString(),
                "rawdata.encryption.key", "key",
                "rawdata.encryption.salt", "salt");
    }

    static Map<String, String> configuration(Map<String, String> encryption, String... keyValues) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.putAll(encryption);
        for (int i = 0; i < keyValues.length; i += 2) {
            if (keyValues[i + 1] == null) {
                configuration.remove(keyValues[i]);
            } else {
                configuration.put(keyValues[i], keyValues[i + 1]);
            }
        }
        return configuration;
    }

    static void assertRefused(String message, Map<String, String> configuration) {
        RawdataClientContentStoreInitializer initializer = new RawdataClientContentStoreInitializer();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> initializer.initialize(configuration));
        assertEquals(message, e.getMessage());
        assertNull(e.getCause(), "the cause would name the secret");
    }

    @Test
    void thatNoEncryptionSettingMeansNoEncryption() {
        try (ContentStore store = new RawdataClientContentStoreInitializer().initialize(configuration(Map.of()))) {
            assertNotNull(store.contentStream());
        }
    }

    // what the store writes is the content encrypted with the key derived from the password and the salt it read
    @Test
    void thatKeyAndSaltFromMountedFilesEncrypt() throws Exception {
        assertEncrypts(configuration(mounted(secrets, "a made-up password", "a made-up salt")), "a made-up password", "a made-up salt");
    }

    @Test
    void thatKeyAndSaltFromASecretsFileEncrypt() throws Exception {
        Path file = secrets.resolve("encryption.secrets");
        Files.writeString(file, "content-key=a made-up password\ncontent-salt=a made-up salt\n", StandardCharsets.UTF_8);
        assertEncrypts(configuration(Map.of(
                "rawdata.encryption.secrets.provider", "safe-configuration",
                "rawdata.encryption.secrets.property-resource-path", file.toString(),
                "rawdata.encryption.key", "content-key",
                "rawdata.encryption.salt", "content-salt")), "a made-up password", "a made-up salt");
    }

    static void assertEncrypts(Map<String, String> configuration, String password, String salt) throws Exception {
        byte[] content = "PAYLOAD".getBytes(StandardCharsets.UTF_8);
        try (ContentStore store = new RawdataClientContentStoreInitializer().initialize(configuration)) {
            HttpRequestInfo httpRequestInfo = new HttpRequestInfo(CorrelationIds.create(), null, -1, new Headers(), new Headers(), -1);
            store.bufferDocument("topic", "1", "entry", content, httpRequestInfo);
            store.publish("topic", "1");
            try (ContentStreamConsumer consumer = store.contentStream().consumer("topic")) {
                ContentStreamBuffer message = consumer.receive(1, TimeUnit.SECONDS);
                assertNotNull(message);
                byte[] stored = message.get("entry");
                assertFalse(new String(stored, StandardCharsets.ISO_8859_1).contains("PAYLOAD"), "stored in clear");
                EncryptionClient client = new EncryptionClient(Algorithm.AES256);
                SecretKey key = RawdataClientContentStore.deriveKey(client, password.toCharArray(), salt.getBytes(StandardCharsets.UTF_8));
                assertArrayEquals(content, client.decrypt(key, stored));
            }
        }
    }

    @Test
    void thatAKeyOrSaltThatIsNotNamedIsRefused() {
        Map<String, String> encryption = mounted(secrets, "password", "salt");
        assertRefused("Rawdata encryption is configured, but rawdata.encryption.key and rawdata.encryption.salt are not both set",
                configuration(encryption, "rawdata.encryption.salt", null));
        assertRefused("Rawdata encryption is configured, but rawdata.encryption.key and rawdata.encryption.salt are not both set",
                configuration(encryption, "rawdata.encryption.key", null));
        assertRefused("Rawdata encryption is configured, but rawdata.encryption.key and rawdata.encryption.salt are not both set",
                configuration(encryption, "rawdata.encryption.key", " "));
    }

    // a key and a salt written in dc's configuration are not read: without a secrets provider nothing is encrypted
    @Test
    void thatAKeyAndSaltInTheConfigurationAreRefused() {
        assertRefused("Rawdata encryption is configured, but rawdata.encryption.secrets.provider is not set",
                configuration(Map.of("rawdata.encryption.key", "password", "rawdata.encryption.salt", "salt")));
    }

    @Test
    void thatAnEmptyKeyOrSaltIsRefused() {
        assertRefused("Rawdata encryption is configured, but its key is missing or empty",
                configuration(mounted(secrets, "", "salt")));
        assertRefused("Rawdata encryption is configured, but its salt is missing or empty",
                configuration(mounted(secrets, "password", "")));
    }

    @Test
    void thatAMissingSecretIsRefused() {
        Map<String, String> encryption = mounted(secrets, "password", "salt");
        assertRefused("Rawdata encryption is configured, but its key is missing or empty",
                configuration(encryption, "rawdata.encryption.key", "no-such-key"));
        assertRefused("Rawdata encryption is configured, but its salt is missing or empty",
                configuration(encryption, "rawdata.encryption.salt", "no-such-salt"));
    }

    @Test
    void thatAnUnknownProviderIsRefused() {
        assertRefused("Rawdata encryption is configured, but no secrets provider has the name in rawdata.encryption.secrets.provider",
                configuration(mounted(secrets, "password", "salt"), "rawdata.encryption.secrets.provider", "google-secrets-manager"));
    }

    // a provider that cannot start stops the store too: here its directory does not exist
    @Test
    void thatAProviderThatCannotStartIsRefused() {
        Map<String, String> configuration = configuration(mounted(secrets, "password", "salt"),
                "rawdata.encryption.secrets.mounted.directory", secrets.resolve("no-such-directory").toString());
        RawdataClientContentStoreInitializer initializer = new RawdataClientContentStoreInitializer();
        assertThrows(RuntimeException.class, () -> initializer.initialize(configuration));
    }

    @Test
    void thatTheStoreRefusesHalfAKey() {
        RawdataClient client = RawdataClient.create(configuration(Map.of()));
        char[] key = "password".toCharArray();
        byte[] salt = "salt".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> new RawdataClientContentStore(client, key, null));
        assertThrows(IllegalArgumentException.class, () -> new RawdataClientContentStore(client, null, salt));
    }
}
