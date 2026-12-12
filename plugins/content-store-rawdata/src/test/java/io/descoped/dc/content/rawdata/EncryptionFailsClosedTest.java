package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.safe.Secret;
import io.descoped.safe.SecretMemory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Once any data.collector.content.rawdata.encryption.* key is set, the store is created with encryption or not at all: content is never
 * written in clear instead. The keys come from a secrets provider, here a directory of secret files (mounted) or a
 * secrets file (safe-configuration), in guarded memory, as in production.
 */
class EncryptionFailsClosedTest {

    // 32 made-up key bytes
    static final byte[] KEY = "a made-up key of thirty-two byte".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path secrets;

    /**
     * Writes the key as the file {@code key} in the directory, as it is, and gives the encryption settings that read
     * it with the {@code mounted} provider.
     */
    static Map<String, String> mounted(Path directory, byte[] key) {
        try {
            Files.write(directory.resolve("key"), key);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.of(
                "data.collector.content.rawdata.encryption.secrets.provider", "mounted",
                "data.collector.content.rawdata.encryption.secrets.mounted.directory", directory.toString(),
                "data.collector.content.rawdata.encryption.keys", "key");
    }

    static Map<String, String> configuration(Map<String, String> encryption, String... keyValues) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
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
        RawdataContentStoreProvider storeProvider = new RawdataContentStoreProvider();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> storeProvider.initialize(configuration));
        assertEquals(message, e.getMessage());
        assertNull(e.getCause(), "the cause would name the secret");
    }

    @Test
    void thatNoEncryptionSettingMeansNoEncryption() {
        try (ContentStore store = new RawdataContentStoreProvider().initialize(configuration(Map.of()))) {
            assertNotNull(store.contentStream());
        }
    }

    // what the store writes is the content encrypted with the key it read, bound to its place
    @Test
    void thatAKeyFromAMountedFileEncrypts() {
        assertEncrypts(configuration(mounted(secrets, KEY)), "key");
    }

    // a key as Base64 text, with the line break a tool ends its output with
    @Test
    void thatAKeyAsBase64TextEncrypts() {
        assertEncrypts(configuration(mounted(secrets,
                (Base64.getEncoder().encodeToString(KEY) + "\n").getBytes(StandardCharsets.US_ASCII))), "key");
    }

    @Test
    void thatAKeyFromASecretsFileEncrypts() throws Exception {
        Path file = secrets.resolve("encryption.secrets");
        Files.writeString(file, "content-key=" + Base64.getEncoder().encodeToString(KEY) + "\n", StandardCharsets.UTF_8);
        assertEncrypts(configuration(Map.of(
                "data.collector.content.rawdata.encryption.secrets.provider", "safe-configuration",
                "data.collector.content.rawdata.encryption.secrets.property-resource-path", file.toString(),
                "data.collector.content.rawdata.encryption.keys", "content-key")), "content-key");
    }

    static void assertEncrypts(Map<String, String> configuration, String keyId) {
        byte[] content = "PAYLOAD".getBytes(StandardCharsets.UTF_8);
        try (ContentStore store = new RawdataContentStoreProvider().initialize(configuration)) {
            FetchInfo fetchInfo = FetchInfo.http(List.of(), null, -1, Map.of(), Map.of(), -1);
            store.bufferDocument("topic", "1", "entry", content, fetchInfo);
            store.publish("topic", "1");
            try (ContentStreamConsumer consumer = store.contentStream().consumer("topic")) {
                ContentStreamBuffer message = consumer.receive(1, TimeUnit.SECONDS);
                assertNotNull(message);
                byte[] stored = message.get("entry");
                assertFalse(new String(stored, StandardCharsets.ISO_8859_1).contains("PAYLOAD"), "stored in clear");
                try (SecretMemory memory = SecretMemory.create(Map.of("safe.memory.lock", "preferred"));
                     Secret key = memory.fromBytes(KEY.clone());
                     ContentKeys keys = ContentKeys.of(Map.of("safe.memory.lock", "preferred"), Map.of(keyId, key))) {
                    assertArrayEquals(content, keys.decrypt("topic", "1", "entry", stored));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    @Test
    void thatNoKeyNamedIsRefused() {
        Map<String, String> encryption = mounted(secrets, KEY);
        assertRefused("Rawdata encryption is configured, but data.collector.content.rawdata.encryption.keys names no key",
                configuration(encryption, "data.collector.content.rawdata.encryption.keys", null));
        assertRefused("Rawdata encryption is configured, but data.collector.content.rawdata.encryption.keys names no key",
                configuration(encryption, "data.collector.content.rawdata.encryption.keys", " "));
        assertRefused("Rawdata encryption is configured, but data.collector.content.rawdata.encryption.keys has an empty name",
                configuration(encryption, "data.collector.content.rawdata.encryption.keys", "key,,other"));
        assertRefused("Rawdata encryption is configured, but data.collector.content.rawdata.encryption.keys names the key key twice",
                configuration(encryption, "data.collector.content.rawdata.encryption.keys", "key, key"));
    }

    // a key written in dc's configuration is not read: without a secrets provider nothing is encrypted
    @Test
    void thatAKeyInTheConfigurationIsRefused() {
        assertRefused("Rawdata encryption is configured, but data.collector.content.rawdata.encryption.secrets.provider is not set",
                configuration(Map.of("data.collector.content.rawdata.encryption.keys", "a-key")));
    }

    // a key of another length, or text that is not Base64 of 32 bytes, is refused by its name alone
    @Test
    void thatAKeyThatIsNot32BytesIsRefused() {
        String refused = "Rawdata encryption is configured, but the content key key is not 32 bytes, or 44 characters"
                + " of Base64 of 32 bytes";
        for (byte[] key : List.of(new byte[0], new byte[31], new byte[33],
                Base64.getEncoder().encodeToString(new byte[31]).getBytes(StandardCharsets.US_ASCII),
                Base64.getEncoder().encodeToString(new byte[33]).getBytes(StandardCharsets.US_ASCII),
                (Base64.getEncoder().encodeToString(KEY) + " ").getBytes(StandardCharsets.US_ASCII),
                Base64.getUrlEncoder().encodeToString(new byte[]{-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
                        -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1})
                        .getBytes(StandardCharsets.US_ASCII))) {
            assertRefused(refused, configuration(mounted(secrets, key)));
        }
    }

    @Test
    void thatAMissingKeyIsRefused() {
        assertRefused("Rawdata encryption is configured, but the key no-such-key is not found",
                configuration(mounted(secrets, KEY), "data.collector.content.rawdata.encryption.keys", "key, no-such-key"));
    }

    @Test
    void thatAnUnknownProviderIsRefused() {
        assertRefused("Rawdata encryption is configured, but no secrets provider has the name in data.collector.content.rawdata.encryption.secrets.provider",
                configuration(mounted(secrets, KEY), "data.collector.content.rawdata.encryption.secrets.provider", "google-secrets-manager"));
    }

    // a provider that cannot start stops the store too: here its directory does not exist
    @Test
    void thatAProviderThatCannotStartIsRefused() {
        Map<String, String> configuration = configuration(mounted(secrets, KEY),
                "data.collector.content.rawdata.encryption.secrets.mounted.directory", secrets.resolve("no-such-directory").toString());
        RawdataContentStoreProvider storeProvider = new RawdataContentStoreProvider();
        assertThrows(RuntimeException.class, () -> storeProvider.initialize(configuration));
    }

    // without keys the store writes the content as given
    @Test
    void thatAStoreWithoutKeysDoesNotEncrypt() throws Exception {
        try (ContentStore store = new RawdataClientContentStore(RawdataClient.create(configuration(Map.of())))) {
            FetchInfo fetchInfo = FetchInfo.http(List.of(), null, -1, Map.of(), Map.of(), -1);
            store.bufferDocument("topic", "1", "entry", "PAYLOAD".getBytes(StandardCharsets.UTF_8), fetchInfo);
            store.publish("topic", "1");
            try (ContentStreamConsumer consumer = store.contentStream().consumer("topic")) {
                assertArrayEquals("PAYLOAD".getBytes(StandardCharsets.UTF_8),
                        consumer.receive(1, TimeUnit.SECONDS).get("entry"));
            }
        }
    }
}
