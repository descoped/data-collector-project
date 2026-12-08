package io.descoped.dc.core.certificate;

import io.descoped.safe.Secret;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.secrets.api.SecretNotFoundException;
import io.descoped.service.provider.api.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The business certificate bundle read from the secrets provider named in {@value #PROVIDER_KEY}, configured with the
 * {@code data.collector.sslBundle.secrets.*} keys, which it is given as {@code secrets.*}.
 */
public class SecretManagerSSLResource implements BusinessSSLResource {

    /**
     * The configuration key of the secrets provider that holds the bundle. When it is set, the server reads its one
     * bundle from that provider instead of scanning a directory.
     */
    public static final String PROVIDER_KEY = "data.collector.sslBundle.secrets.provider";

    private static final Logger LOG = LoggerFactory.getLogger(SecretManagerSSLResource.class);

    private static final String BUNDLE = "data.collector.sslBundle.";
    private static final String SECRETS = BUNDLE + "secrets.";
    // the guarded memory the secrets client keeps the bundle in (safe-buffers)
    private static final String MEMORY = BUNDLE + "safe.";

    private final Map<String, String> configuration;
    private final SecretManagerClient secretManagerClient;

    /**
     * Creates the resource from the configuration, with a secrets client of the provider in {@value #PROVIDER_KEY}.
     *
     * @param configuration the configuration, copied: the {@code data.collector.sslBundle.*} keys, which name the
     *                      bundle, its type and the secrets that hold it
     * @throws IllegalStateException when {@value #PROVIDER_KEY} is not set, or names no secrets provider
     * @throws NullPointerException  when the configuration is {@code null}, or a bundle key in it has a {@code null}
     *                               value
     */
    public SecretManagerSSLResource(Map<String, String> configuration) {
        this.configuration = configuration.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith(BUNDLE))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<String, String> secretsConfiguration = secretsConfiguration(this.configuration);
        String provider = secretsConfiguration.get("secrets.provider");
        if (provider == null) {
            throw new IllegalStateException("The certificate bundle has no secrets provider: " + PROVIDER_KEY + " is not set");
        }
        LOG.info("Create BusinessSSL resource provider: {}", provider);
        this.secretManagerClient = client(secretsConfiguration);
    }

    // a provider name no secrets provider has is refused with the setting's name, never the provider's own message
    private static SecretManagerClient client(Map<String, String> secretsConfiguration) {
        try {
            return SecretManagerClient.create(secretsConfiguration);
        } catch (ProviderException _) {
            throw new IllegalStateException("The certificate bundle's secrets provider cannot be made: no secrets "
                    + "provider has the name in " + PROVIDER_KEY);
        }
    }

    // the configuration of the secrets client: every data.collector.sslBundle.secrets.* and .safe.* key, as secrets.*
    // and safe.*
    static Map<String, String> secretsConfiguration(Map<String, String> configuration) {
        Map<String, String> secrets = new LinkedHashMap<>();
        configuration.forEach((key, value) -> {
            if (key.startsWith(SECRETS) || key.startsWith(MEMORY)) {
                secrets.put(key.substring(BUNDLE.length()), value);
            }
        });
        return secrets;
    }

    @Override
    public String getType() {
        return configuration.get(BUNDLE + "type");
    }

    @Override
    public String bundleName() {
        return configuration.get(BUNDLE + "name");
    }

    @Override
    public char[] publicCertificate() {
        return isPEM() ? chars(BUNDLE + "publicCertificate") : new char[0];
    }

    @Override
    public char[] privateCertificate() {
        return isPEM() ? chars(BUNDLE + "privateCertificate") : new char[0];
    }

    @Override
    public byte[] archiveCertificate() {
        return isPEM() ? new byte[0] : bytes(BUNDLE + "archiveCertificate");
    }

    @Override
    public char[] trustCertificates() {
        // once configured, the trust anchors must be there: a handshake that fails later would hide the cause
        if (!configuration.containsKey(BUNDLE + "trustCertificates")) {
            return new char[0];
        }
        char[] certificates = chars(BUNDLE + "trustCertificates");
        if (certificates.length == 0) {
            throw new IllegalStateException("The secret named by data.collector.sslBundle.trustCertificates is missing or empty");
        }
        return certificates;
    }

    @Override
    public char[] passphrase() {
        return chars(BUNDLE + "passphrase");
    }

    @Override
    public void close() {
        secretManagerClient.close();
    }

    /*
     * The secret named by the key, as a copy that the caller owns: the JDK's KeyStore and KeyManagerFactory and
     * BouncyCastle's PEM parser take the bundle as char[] and byte[], so the copy leaves the callback, and the
     * certificate factory wipes it once the bundle's SSLContext is built (CertificateBundle.dispose). The value is
     * decoded from strict UTF-8 in guarded memory, and the library wipes its own copy when the callback returns. A key
     * that is not set, or a secret that is not found, is empty.
     */
    private char[] chars(String key) {
        String name = configuration.get(key);
        if (name == null) {
            return new char[0];
        }
        try (Secret secret = secretManagerClient.read(name)) {
            return secret.withChars(char[]::clone);
        } catch (SecretNotFoundException _) {
            return new char[0];
        }
    }

    // as bytes, for the archive; a key that is not set, or a secret that is not found, is null
    private byte[] bytes(String key) {
        String name = configuration.get(key);
        if (name == null) {
            return null;
        }
        try (Secret secret = secretManagerClient.read(name)) {
            return secret.withBytes(byte[]::clone);
        } catch (SecretNotFoundException _) {
            return null;
        }
    }
}
