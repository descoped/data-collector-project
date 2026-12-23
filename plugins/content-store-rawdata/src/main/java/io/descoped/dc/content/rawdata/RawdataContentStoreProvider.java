package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.safe.Secret;
import io.descoped.safe.crypto.Capability;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.secrets.api.SecretNotFoundException;
import io.descoped.service.provider.api.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Creates the {@code rawdata} content store from the configuration: the rawdata client provider and, optionally, the
 * secrets provider that holds the keys the content is encrypted with.
 */
public class RawdataContentStoreProvider implements ContentStoreProvider {

    /**
     * Creates the provider; the service loader calls it.
     */
    public RawdataContentStoreProvider() {
        // no state
    }

    @Override
    public String name() {
        return "rawdata";
    }

    private static final Logger LOG = LoggerFactory.getLogger(RawdataContentStoreProvider.class);

    private static final String ENCRYPTION = "data.collector.content.rawdata.encryption.";
    private static final String SECRETS = ENCRYPTION + "secrets.";
    // the guarded memory the secrets client and the content keys are kept in (safe-buffers)
    private static final String MEMORY = ENCRYPTION + "safe.";
    private static final String ENCRYPTION_PROVIDER = SECRETS + "provider";
    private static final String ENCRYPTION_KEYS = ENCRYPTION + "keys";
    // rawdata-client's folder of the writes it buffers before they are stored
    private static final String TEMP_FOLDER = "local-temp-folder";

    @Override
    public Set<String> configurationKeys() {
        return Set.of("rawdata.client.provider");
    }

    /*
     * Encryption of content, optional (P is data.collector.content.rawdata.encryption):
     *
     * P.secrets.provider = the secrets-client provider that holds the keys
     *                      (safe-configuration, mounted, google-secret-manager, aws-secrets-manager)
     * P.secrets.*        = the provider's own keys, given to it as secrets.* (secrets.mounted.directory,
     *                      secrets.project-id, secrets.region, ...)
     * P.safe.*           = guarded memory, of the secrets client and the content keys, as safe.*
     *                      (safe.memory.guard, safe.memory.lock)
     * P.keys             = the names of the secrets that hold the keys, newest first, separated by commas: the first
     *                      encrypts, each decrypts what names it; a name is the key's id in each ciphertext
     *
     * Without any P.* key the content is not encrypted. Once any is set, encryption fails closed: no provider, an
     * unknown provider, a provider that cannot start, no key named, a name given twice, or a key that is not found or
     * is not 32 bytes (or 44 characters of Base64 of 32 bytes), or a platform whose OpenSSL lacks the random generator
     * or AES-256-GCM, stops the store from being created; content is never written in clear instead. The keys go from the provider's guarded memory to the store's, and are never in dc's
     * configuration or on the Java heap.
     */

    @Override
    public ContentStore initialize(Map<String, String> configuration) {
        if (LOG.isInfoEnabled()) {
            LOG.info("Content store: {}", configuration.get("data.collector.content.store"));

            LOG.info("Rawdata client provider: {}", configuration.get("rawdata.client.provider"));
            LOG.info("Rawdata encryption enabled: {}", isEncryptionConfigured(configuration));
        }

        RawdataLimits limits = RawdataLimits.of(configuration);
        if (!isEncryptionConfigured(configuration)) {
            return new RawdataClientContentStore(RawdataClient.create(configuration), limits, null);
        }

        Map<String, String> secretsConfiguration = secretsConfiguration(configuration);
        if (!secretsConfiguration.containsKey("secrets.provider")) {
            throw new IllegalStateException("Rawdata encryption is configured, but " + ENCRYPTION_PROVIDER + " is not set");
        }
        List<String> keyNames = keyNames(configuration.get(ENCRYPTION_KEYS));
        // a platform whose OpenSSL lacks what encryption needs stops the store here, with the reason, not at the first write
        Capability.require(Capability.RANDOM, Capability.AES_256_GCM);
        if (LOG.isInfoEnabled()) {
            LOG.info("Rawdata encryption: {} key(s) from the secrets provider {}, writing with {}", keyNames.size(),
                    secretsConfiguration.get("secrets.provider"), keyNames.getFirst());
        }

        // the keys are read and copied into the store's guarded memory before the rawdata client is opened, so a key
        // that is refused leaves nothing open
        ContentKeys keys = keys(secretsConfiguration, keyNames);
        try {
            return new RawdataClientContentStore(RawdataClient.create(configuration), limits, keys);
        } catch (RuntimeException | Error e) {
            keys.close();
            throw e;
        }
    }

    /**
     * A store beside another on the same storage: the rawdata client buffers its writes in {@code local-temp-folder},
     * which two clients of one process must not share, so this one buffers in the folder with {@code -} and the
     * purpose after its name ({@code /rawdata/temp-recovery}).
     */
    @Override
    public ContentStore initializeBeside(Map<String, String> configuration, String purpose) {
        return initialize(beside(configuration, purpose));
    }

    // the configuration of a store beside another: its own folder of buffered writes, when the provider has one
    static Map<String, String> beside(Map<String, String> configuration, String purpose) {
        Map<String, String> beside = new LinkedHashMap<>(configuration);
        String folder = configuration.get(TEMP_FOLDER);
        if (folder != null && !folder.isBlank()) {
            beside.put(TEMP_FOLDER, folder + "-" + purpose);
        }
        return beside;
    }

    // the names of data.collector.content.rawdata.encryption.keys, in their order; none, an empty one or one given twice stops the store
    static List<String> keyNames(String listed) {
        if (listed == null || listed.isBlank()) {
            throw new IllegalStateException("Rawdata encryption is configured, but " + ENCRYPTION_KEYS + " names no key");
        }
        List<String> names = new ArrayList<>();
        for (String name : listed.split(",", -1)) {
            String trimmed = name.strip();
            if (trimmed.isEmpty()) {
                throw new IllegalStateException("Rawdata encryption is configured, but " + ENCRYPTION_KEYS
                        + " has an empty name");
            }
            if (names.contains(trimmed)) {
                throw new IllegalStateException("Rawdata encryption is configured, but " + ENCRYPTION_KEYS
                        + " names the key " + trimmed + " twice");
            }
            names.add(trimmed);
        }
        return names;
    }

    // each named key from the provider, copied into guarded memory of the store's; the provider's copies are closed
    private static ContentKeys keys(Map<String, String> secretsConfiguration, List<String> names) {
        Map<String, Secret> read = new LinkedHashMap<>();
        try (SecretManagerClient secrets = client(secretsConfiguration)) {
            try {
                for (String name : names) {
                    read.put(name, read(secrets, name));
                }
                return ContentKeys.of(memoryConfiguration(secretsConfiguration), read);
            } catch (IllegalArgumentException e) {
                // the message names the key's id, never the key, and the refusal has no cause
                String message = e.getMessage();
                throw new IllegalStateException("Rawdata encryption is configured, but "
                        + Character.toLowerCase(message.charAt(0)) + message.substring(1));
            } finally {
                read.values().forEach(Secret::close);
            }
        }
    }

    // any data.collector.content.rawdata.encryption.* key turns encryption on, and then it must succeed
    static boolean isEncryptionConfigured(Map<String, String> configuration) {
        return configuration.keySet().stream().anyMatch(key -> key.startsWith(ENCRYPTION));
    }

    // the configuration of the secrets client and of guarded memory: every data.collector.content.rawdata.encryption.secrets.* and .safe.*
    // key, as secrets.* and safe.*
    static Map<String, String> secretsConfiguration(Map<String, String> configuration) {
        Map<String, String> secrets = new LinkedHashMap<>();
        configuration.forEach((key, value) -> {
            if (key.startsWith(SECRETS) || key.startsWith(MEMORY)) {
                secrets.put(key.substring(ENCRYPTION.length()), value);
            }
        });
        return secrets;
    }

    private static SecretManagerClient client(Map<String, String> secretsConfiguration) {
        try {
            return SecretManagerClient.create(secretsConfiguration);
        } catch (ProviderException _) {
            throw new IllegalStateException("Rawdata encryption is configured, but no secrets provider has the name in "
                    + ENCRYPTION_PROVIDER);
        }
    }

    // a key that is not found stops the store; the message names the key's name, never the key
    private static Secret read(SecretManagerClient secrets, String name) {
        try {
            return secrets.read(name);
        } catch (SecretNotFoundException _) {
            throw new IllegalStateException("Rawdata encryption is configured, but the key " + name + " is not found");
        }
    }

    // the safe.* keys of the secrets client's configuration: the store's guarded memory is configured as the client's
    private static Map<String, String> memoryConfiguration(Map<String, String> secretsConfiguration) {
        Map<String, String> memory = new LinkedHashMap<>();
        secretsConfiguration.forEach((key, value) -> {
            if (key.startsWith("safe.")) {
                memory.put(key, value);
            }
        });
        return memory;
    }
}
