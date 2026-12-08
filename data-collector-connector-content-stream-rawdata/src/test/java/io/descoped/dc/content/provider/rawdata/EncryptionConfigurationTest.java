package io.descoped.dc.content.provider.rawdata;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.descoped.dc.content.provider.rawdata.RawdataClientContentStoreInitializer.keyNames;
import static io.descoped.dc.content.provider.rawdata.RawdataClientContentStoreInitializer.secretsConfiguration;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The secrets client and guarded memory are configured from the rawdata.encryption.secrets.* and .safe.* keys, and
 * the keys are named, newest first, by rawdata.encryption.keys.
 */
public class EncryptionConfigurationTest {

    @Test
    void thatNoSecretsKeyMeansAnEmptySecretsConfiguration() {
        assertTrue(secretsConfiguration(Map.of()).isEmpty());
        assertTrue(secretsConfiguration(Map.of("rawdata.encryption.keys", "key")).isEmpty());
    }

    // every rawdata.encryption.secrets.* key is the provider's own secrets.* key, every rawdata.encryption.safe.* key
    // guarded memory's safe.* key, and nothing else is passed
    @Test
    void thatTheSecretsKeysArePassedToTheProvider() {
        assertEquals(Map.of(
                "secrets.provider", "google-secret-manager",
                "secrets.project-id", "my-project",
                "secrets.credentials", "metadata",
                "safe.memory.lock", "preferred"), secretsConfiguration(Map.of(
                "rawdata.client.provider", "memory",
                "rawdata.encryption.keys", "key-2, key-1",
                "rawdata.encryption.secrets.provider", "google-secret-manager",
                "rawdata.encryption.secrets.project-id", "my-project",
                "rawdata.encryption.secrets.credentials", "metadata",
                "rawdata.encryption.safe.memory.lock", "preferred",
                "secrets.provider", "safe-configuration",
                "safe.memory.guard", "off")));
    }

    // the names in their order, the newest first, without the spaces around them
    @Test
    void thatTheKeysAreNamedInTheirOrder() {
        assertEquals(List.of("dc-2026-12", "dc-2026-06", "dc-2025-12"), keyNames(" dc-2026-12, dc-2026-06 ,dc-2025-12"));
        assertEquals(List.of("only"), keyNames("only"));
    }
}
