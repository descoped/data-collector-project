package io.descoped.dc.content.provider.rawdata;

import io.descoped.encryption.client.Algorithm;
import io.descoped.encryption.client.EncryptionClient;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static io.descoped.dc.content.provider.rawdata.RawdataClientContentStoreInitializer.secretsConfiguration;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The secrets client is configured from the rawdata.encryption.secrets.* keys, and the content key is derived as
 * encryption-util 2.0.1 derived it.
 */
public class EncryptionConfigurationTest {

    @Test
    void thatNoSecretsKeyMeansAnEmptySecretsConfiguration() {
        assertTrue(secretsConfiguration(Map.of()).isEmpty());
        assertTrue(secretsConfiguration(Map.of("rawdata.encryption.key", "key", "rawdata.encryption.salt", "salt")).isEmpty());
    }

    // every rawdata.encryption.secrets.* key is the provider's own secrets.* key, and nothing else is passed
    @Test
    void thatTheSecretsKeysArePassedToTheProvider() {
        assertEquals(Map.of(
                "secrets.provider", "google-secret-manager",
                "secrets.project-id", "my-project",
                "secrets.credentials", "metadata",
                "secrets.memory.lock", "preferred"), secretsConfiguration(Map.of(
                "rawdata.client.provider", "memory",
                "rawdata.encryption.key", "key-secret",
                "rawdata.encryption.salt", "salt-secret",
                "rawdata.encryption.secrets.provider", "google-secret-manager",
                "rawdata.encryption.secrets.project-id", "my-project",
                "rawdata.encryption.secrets.credentials", "metadata",
                "rawdata.encryption.secrets.memory.lock", "preferred",
                "secrets.provider", "safe-configuration")));
    }

    @Test
    void thatTheKeyIsDerivedAs2xDid() {
        EncryptionClient client = new EncryptionClient(Algorithm.AES256);
        char[] password = "password".toCharArray();
        byte[] salt = "a-salt-of-16-bytes".getBytes(StandardCharsets.UTF_8);
        SecretKey derived = RawdataClientContentStore.deriveKey(client, password, salt);
        SecretKey legacy = client.deriveKey(password, salt, EncryptionClient.LEGACY_PBKDF2_ITERATIONS);
        assertArrayEquals(legacy.getEncoded(), derived.getEncoded());
        byte[] plaintext = "content".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(plaintext, client.decrypt(legacy, client.encrypt(derived, plaintext)));
    }

    @Test
    void thatAShortSaltStillWorks() {
        EncryptionClient client = new EncryptionClient(Algorithm.AES256);
        assertNotNull(RawdataClientContentStore.deriveKey(client, "password".toCharArray(), "salt".getBytes(StandardCharsets.UTF_8)));
    }
}
