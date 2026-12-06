package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.spi.RawdataLimits;
import io.descoped.secrets.api.Secret;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.secrets.api.SecretNotFoundException;
import io.descoped.service.provider.api.ProviderException;
import io.descoped.service.provider.api.ProviderName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Creates the {@code rawdata} content store from the configuration: the rawdata client provider and, optionally, the
 * secrets provider that holds the encryption key and salt.
 */
@ProviderName("rawdata")
public class RawdataClientContentStoreInitializer implements ContentStoreInitializer {

    /**
     * Creates the initializer; the service loader calls it.
     */
    public RawdataClientContentStoreInitializer() {
        // no state
    }

    private static final Logger LOG = LoggerFactory.getLogger(RawdataClientContentStoreInitializer.class);

    private static final String ENCRYPTION = "rawdata.encryption.";
    private static final String SECRETS = ENCRYPTION + "secrets.";
    private static final String ENCRYPTION_PROVIDER = SECRETS + "provider";
    private static final String ENCRYPTION_KEY = ENCRYPTION + "key";
    private static final String ENCRYPTION_SALT = ENCRYPTION + "salt";

    @Override
    public Set<String> configurationKeys() {
        return Set.of("rawdata.client.provider");
    }

    /*
     * Encryption of content, optional:
     *
     * rawdata.encryption.secrets.provider = the secrets-client provider that holds the key and the salt
     *                                       (safe-configuration, mounted, google-secret-manager, aws-secrets-manager)
     * rawdata.encryption.secrets.*        = the provider's own keys, given to it as secrets.* (secrets.mounted.directory,
     *                                       secrets.project-id, secrets.region, secrets.memory.lock, ...)
     * rawdata.encryption.key              = the name of the secret that holds the password
     * rawdata.encryption.salt             = the name of the secret that holds the salt
     *
     * Without any rawdata.encryption.* key the content is not encrypted. Once any is set, encryption fails closed: no
     * provider, an unknown provider, a provider that cannot start, or a key or salt that is not named, not found or
     * empty stops the store from being created; content is never written in clear instead. The values stay in the
     * provider's guarded memory until the content key is derived from them, and are never in dc's configuration.
     */

    @Override
    public ContentStore initialize(Map<String, String> configuration) {
        if (LOG.isInfoEnabled()) {
            LOG.info("Content stream connector: {}", configuration.get("content.stream.connector"));

            LOG.info("Rawdata client provider: {}", configuration.get("rawdata.client.provider"));
            LOG.info("Rawdata encryption enabled: {}", isEncryptionConfigured(configuration));
        }

        RawdataLimits limits = RawdataLimits.of(configuration);
        if (!isEncryptionConfigured(configuration)) {
            return new RawdataClientContentStore(RawdataClient.create(configuration), null, null, limits);
        }

        Map<String, String> secretsConfiguration = secretsConfiguration(configuration);
        if (!secretsConfiguration.containsKey("secrets.provider")) {
            throw new IllegalStateException("Rawdata encryption is configured, but " + ENCRYPTION_PROVIDER + " is not set");
        }
        String keyName = configuration.get(ENCRYPTION_KEY);
        String saltName = configuration.get(ENCRYPTION_SALT);
        if (keyName == null || keyName.isBlank() || saltName == null || saltName.isBlank()) {
            throw new IllegalStateException("Rawdata encryption is configured, but " + ENCRYPTION_KEY + " and " + ENCRYPTION_SALT
                    + " are not both set");
        }
        if (LOG.isInfoEnabled()) {
            LOG.info("Rawdata encryption: key and salt from the secrets provider {}", secretsConfiguration.get("secrets.provider"));
        }

        // the rawdata client is opened before the secrets are read, so the callbacks below only derive the key; it is
        // closed when the store is not made
        RawdataClient rawdataClient = RawdataClient.create(configuration);
        try (SecretManagerClient secrets = client(secretsConfiguration);
             Secret key = read(secrets, keyName, "key");
             Secret salt = read(secrets, saltName, "salt")) {
            // the password and the salt reach the heap only as the arrays of these callbacks, which the library
            // wipes when they return: the JDK derives the content key from a char[] and a byte[] (PBEKeySpec)
            return key.withChars(password -> salt.withBytes(saltBytes ->
                    new RawdataClientContentStore(rawdataClient, password, saltBytes, limits)));
        } catch (RuntimeException | Error e) {
            try {
                rawdataClient.close();
            } catch (RuntimeException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    // any rawdata.encryption.* key turns encryption on, and then it must succeed
    static boolean isEncryptionConfigured(Map<String, String> configuration) {
        return configuration.keySet().stream().anyMatch(key -> key.startsWith(ENCRYPTION));
    }

    // the configuration of the secrets client: every rawdata.encryption.secrets.* key, as secrets.*
    static Map<String, String> secretsConfiguration(Map<String, String> configuration) {
        Map<String, String> secrets = new LinkedHashMap<>();
        configuration.forEach((key, value) -> {
            if (key.startsWith(SECRETS)) {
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

    // a secret that is not found or is empty stops the store; the message names the setting, never the secret
    private static Secret read(SecretManagerClient secrets, String name, String what) {
        Secret secret;
        try {
            secret = secrets.read(name);
        } catch (SecretNotFoundException _) {
            throw new IllegalStateException("Rawdata encryption is configured, but its " + what + " is missing or empty");
        }
        if (secret.length() == 0) {
            secret.close();
            throw new IllegalStateException("Rawdata encryption is configured, but its " + what + " is missing or empty");
        }
        return secret;
    }
}
