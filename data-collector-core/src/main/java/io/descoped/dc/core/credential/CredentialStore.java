package io.descoped.dc.core.credential;

import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.SecretSource;
import io.descoped.secrets.api.Secret;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.secrets.api.SecretManagerException;
import io.descoped.secrets.api.SecretNotFoundException;
import io.descoped.service.provider.api.ProviderException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The credentials of a worker: the secrets a specification names ({@code secret 'name'}, {@code client key "name"},
 * {@code client secret "name"}), read from the worker's secrets provider, and the issuers the operator binds each
 * named credential to.
 * <ul>
 *     <li>The secrets provider is configured as the certificate bundle's is: {@value #PROVIDER_KEY} names it, and every
 *     {@code data.collector.secrets.*} key is given to it as {@code secrets.*} (for {@code safe-configuration},
 *     {@code data.collector.secrets.property-resource-path}). Without it, a read fails: a specification that names a
 *     secret fails closed. The client is opened at the first read and closed with {@link #close()}, at the end of each
 *     run; a later run opens it again.</li>
 *     <li>A secret is read into guarded memory and used inside the client's callback: its text is appended to the text
 *     being filled in, or its bytes are given to the code that signs with them, and the guarded copy is closed when
 *     the callback returns. Nothing here keeps a value.</li>
 *     <li>{@code data.collector.credentials.<name>.issuers} lists the issuers, separated by commas or spaces, that the
 *     credential of the name (a key, a client secret, or a certificate bundle a {@code client certificate} or
 *     {@code client tls} names) may go to. An {@code oauth} login whose issuer is not among those of its credential is
 *     refused at the start of the run, before any credential is sent; a credential with no binding goes to no
 *     issuer.</li>
 * </ul>
 */
public final class CredentialStore implements SecretSource, AutoCloseable {

    /**
     * The configuration key that names the secrets provider of the worker's secrets.
     */
    public static final String PROVIDER_KEY = "data.collector.secrets.provider";

    /**
     * The prefix of the configuration keys that bind a credential to issuers:
     * {@code data.collector.credentials.<name>.issuers}.
     */
    public static final String CREDENTIALS_PREFIX = "data.collector.credentials.";

    /**
     * The suffix of a binding's key.
     */
    public static final String ISSUERS_SUFFIX = ".issuers";

    private static final String SECRETS_PREFIX = "data.collector.secrets.";
    private static final String STRIPPED = "data.collector.";

    private final Map<String, String> secretsConfiguration;
    private final Map<String, Set<String>> bindings;
    private SecretManagerClient client;

    private CredentialStore(Map<String, String> secretsConfiguration, Map<String, Set<String>> bindings) {
        this.secretsConfiguration = secretsConfiguration;
        this.bindings = bindings;
    }

    /**
     * The credentials a configuration gives.
     *
     * @param configuration the configuration
     * @return the store
     */
    public static CredentialStore of(Map<String, String> configuration) {
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, Set<String>> bindings = new LinkedHashMap<>();
        configuration.forEach((key, value) -> {
            if (value == null) {
                return;
            }
            if (key.startsWith(SECRETS_PREFIX)) {
                secrets.put(key.substring(STRIPPED.length()), value);
            } else if (key.startsWith(CREDENTIALS_PREFIX) && key.endsWith(ISSUERS_SUFFIX)
                    && key.length() > CREDENTIALS_PREFIX.length() + ISSUERS_SUFFIX.length()) {
                Set<String> issuers = new LinkedHashSet<>();
                for (String issuer : value.split("[,\\s]+")) {
                    if (!issuer.isBlank()) {
                        issuers.add(issuer.strip());
                    }
                }
                bindings.put(key.substring(CREDENTIALS_PREFIX.length(), key.length() - ISSUERS_SUFFIX.length()),
                        Collections.unmodifiableSet(issuers));
            }
        });
        return new CredentialStore(Map.copyOf(secrets), Collections.unmodifiableMap(bindings));
    }

    /**
     * Whether a credential may go to an issuer: the operator bound it to that issuer, exactly as the login names it.
     *
     * @param credential the name of the credential
     * @param issuer     the issuer, filled in
     * @return {@code true} when it may
     */
    public boolean bound(String credential, String issuer) {
        return bindings.getOrDefault(credential, Set.of()).contains(issuer);
    }

    @Override
    public void append(String name, StringBuilder text) {
        withSecret(name, secret -> secret.withChars(text::append));
    }

    /**
     * Gives the bytes of a secret to an action, inside the guarded memory's callback: the copy the action gets is wiped
     * when it returns.
     *
     * @param name   the name of the secret
     * @param action what uses the bytes; it keeps nothing of them
     * @param <R>    what it gives
     * @return what the action gives
     * @throws EvaluationException when the secret cannot be read; the message names it, never its value
     */
    public <R> R withBytes(String name, Function<byte[], R> action) {
        return withSecret(name, secret -> secret.withBytes(action));
    }

    private <R> R withSecret(String name, Function<Secret, R> action) {
        try (Secret secret = client().read(name)) {
            return action.apply(secret);
        } catch (SecretNotFoundException _) {
            throw new EvaluationException("The secret '" + name + "' is not in the worker's secrets provider");
        } catch (SecretManagerException e) {
            throw new EvaluationException("The secret '" + name + "' cannot be read from the worker's secrets"
                    + " provider: " + e.getClass().getSimpleName());
        }
    }

    private synchronized SecretManagerClient client() {
        if (client == null) {
            if (secretsConfiguration.get(SecretManagerClient.PROVIDER_KEY) == null) {
                throw new EvaluationException("A secret cannot be read: the worker has no secrets provider ("
                        + PROVIDER_KEY + ")");
            }
            try {
                client = SecretManagerClient.create(secretsConfiguration);
            } catch (ProviderException | IllegalArgumentException | SecretManagerException e) {
                throw new EvaluationException("The worker's secrets provider cannot be made, from the keys "
                        + SECRETS_PREFIX + "*: " + e.getClass().getSimpleName());
            }
        }
        return client;
    }

    /**
     * Closes the secrets client, which wipes what it holds; a later read opens it again.
     */
    @Override
    public synchronized void close() {
        if (client != null) {
            client.close();
            client = null;
        }
    }

    /**
     * The credentials that are bound, never a secret.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "CredentialStore[bound=" + bindings.keySet() + "]";
    }
}
