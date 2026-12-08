package io.descoped.dc.core.credential;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Origin;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.SecretSource;
import io.descoped.dc.core.value.WipedText;
import io.descoped.safe.Secret;
import io.descoped.safe.SecretMemory;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.secrets.api.SecretManagerException;
import io.descoped.secrets.api.SecretNotFoundException;
import io.descoped.service.provider.api.ProviderException;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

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
 *     being filled in, which is wiped ({@link WipedText}), or its bytes are given to the code that signs with them, and
 *     the guarded copy is closed when the callback returns. An {@code oauth} login opens its client secret and its
 *     refresh token ({@link #open}), holds them in guarded memory while it runs, and closes them. Nothing here keeps a
 *     value, and nothing here makes a {@code String} of one.</li>
 *     <li>The one secret written is the refresh token an issuer rotated ({@link #write}), as a new version, copied
 *     into guarded memory before the provider is given it; a login whose refresh token may rotate needs a provider
 *     that can write, which {@link #requireWritable} checks once a process for each provider and name, at the start
 *     of the first run that holds the refresh token.</li>
 *     <li>{@code data.collector.credentials.<name>.issuers} lists the issuers, separated by commas or spaces, that the
 *     credential of the name (a key, a client secret, a refresh token, or a certificate bundle a
 *     {@code client certificate} or {@code client tls} names) may go to. An {@code oauth} login whose issuer is not among those of its credential is
 *     refused at the start of the run, before any credential is sent; a credential with no binding goes to no
 *     issuer.</li>
 *     <li>{@code data.collector.credentials.<name>.origins} lists the origins (scheme, host and port, as
 *     {@code https://api.example.no:8443}), separated by commas or spaces, that the secret of the name may go to as a
 *     value ({@code secret 'name'}): in the URL, a header or the body of a request to one of them. A specification
 *     that names a secret with no such binding is refused at the start of the run ({@link #requireSecretsBound}), and
 *     each request is checked before it is sent ({@link #requireBound}): every secret it reads, directly, through a
 *     name or through a call, must be bound to its origin. A name bound to issuers only is a login's credential, which
 *     a {@code secret} cannot read: it never becomes a value.</li>
 *     <li>The same key binds the key a signer's argument of the type {@code key} names to the origins of the requests
 *     it may sign: a key with no such binding refuses the run at its start ({@link #requireKeyBound}), and a request
 *     to another origin fails before it is signed ({@link #requireSigns}). So a text cannot have a stored key sign for
 *     an origin of its own choosing; a key bound to issuers only signs for its login alone.</li>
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

    /**
     * The suffix of the key that binds a secret to the origins it may go to as a value, and a signer's key to the
     * origins of the requests it may sign.
     */
    public static final String ORIGINS_SUFFIX = ".origins";

    private static final String SECRETS_PREFIX = "data.collector.secrets.";
    // the guarded memory secrets are kept in (safe-buffers): data.collector.safe.*, given as safe.*
    private static final String MEMORY_PREFIX = "data.collector.safe.";
    private static final String STRIPPED = "data.collector.";

    // the secrets this process proved it can write, by provider and name: each is written back once a process
    private static final Set<String> WRITABLE = ConcurrentHashMap.newKeySet();

    private final Map<String, String> secretsConfiguration;
    private final Map<String, Set<String>> bindings;
    private final Map<String, Set<Origin>> origins;
    private SecretManagerClient client;

    private CredentialStore(Map<String, String> secretsConfiguration, Map<String, Set<String>> bindings,
                            Map<String, Set<Origin>> origins) {
        this.secretsConfiguration = secretsConfiguration;
        this.bindings = bindings;
        this.origins = origins;
    }

    /**
     * The credentials a configuration gives.
     *
     * @param configuration the configuration
     * @return the store
     * @throws IllegalArgumentException when a key {@code data.collector.credentials.<name>.origins} lists what is not
     *                                  an origin; the message names the key, never its value
     */
    public static CredentialStore of(Map<String, String> configuration) {
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, Set<String>> bindings = new LinkedHashMap<>();
        Map<String, Set<Origin>> origins = new LinkedHashMap<>();
        configuration.forEach((key, value) -> {
            if (value == null) {
                return;
            }
            if (key.startsWith(SECRETS_PREFIX) || key.startsWith(MEMORY_PREFIX)) {
                secrets.put(key.substring(STRIPPED.length()), value);
            } else if (bindingKey(key, ISSUERS_SUFFIX)) {
                bindings.put(named(key, ISSUERS_SUFFIX), Collections.unmodifiableSet(listed(value)));
            } else if (bindingKey(key, ORIGINS_SUFFIX)) {
                Set<Origin> bound = new LinkedHashSet<>();
                for (String origin : listed(value)) {
                    if (!Origin.isOrigin(origin)) {
                        throw new IllegalArgumentException("The key " + key + " lists what is not an origin: an"
                                + " http or https URL with a host and an optional port, and nothing more");
                    }
                    bound.add(Origin.of(origin));
                }
                origins.put(named(key, ORIGINS_SUFFIX), Collections.unmodifiableSet(bound));
            }
        });
        return new CredentialStore(Map.copyOf(secrets), Collections.unmodifiableMap(bindings),
                Collections.unmodifiableMap(origins));
    }

    private static boolean bindingKey(String key, String suffix) {
        return key.startsWith(CREDENTIALS_PREFIX) && key.endsWith(suffix)
                && key.length() > CREDENTIALS_PREFIX.length() + suffix.length();
    }

    private static String named(String key, String suffix) {
        return key.substring(CREDENTIALS_PREFIX.length(), key.length() - suffix.length());
    }

    // the entries of a binding, separated by commas or spaces
    private static Set<String> listed(String value) {
        Set<String> listed = new LinkedHashSet<>();
        for (String entry : value.split("[,\\s]+")) {
            if (!entry.isBlank()) {
                listed.add(entry.strip());
            }
        }
        return listed;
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

    /**
     * Checks, before a run sends anything, that every {@code secret 'name'} of its specification is bound to the
     * origins it may go to ({@value #ORIGINS_SUFFIX}). A name bound to issuers only is a login's credential, which no
     * {@code secret} reads.
     *
     * @param model the model of the specification
     * @throws ExecutionException when a secret is bound to no origin; the message names its place in the
     *                            specification and its name, never a value
     */
    public void requireSecretsBound(Specification model) {
        for (SecretPlaces.Place place : SecretPlaces.of(model)) {
            if (!origins.containsKey(place.name())) {
                throw new ExecutionException("The secret '" + place.name() + "' in " + place.place() + " is bound to"
                        + " no origin: the operator binds a secret to the origins of the requests it may go into with "
                        + CREDENTIALS_PREFIX + place.name() + ORIGINS_SUFFIX
                        + (bindings.containsKey(place.name()) ? ". It is bound to issuers, as the credential of a"
                        + " login's client, which a secret never reads" : ""));
            }
        }
    }

    /**
     * Checks, before a run sends anything, that the key a signer's argument names is bound to the origins of the
     * requests it may sign ({@value #ORIGINS_SUFFIX}). A key bound to issuers only signs for its login alone.
     *
     * @param place where the argument is: the signer and the argument
     * @param key   the name of the key
     * @throws ExecutionException when the key is bound to no origin; the message names its place and its name
     */
    public void requireKeyBound(String place, String key) {
        if (!origins.containsKey(key)) {
            throw new ExecutionException("The key '" + key + "' in " + place + " is bound to no origin: the operator"
                    + " binds a key to the origins of the requests it may sign with " + CREDENTIALS_PREFIX + key
                    + ORIGINS_SUFFIX + (bindings.containsKey(key) ? ". It is bound to issuers, as the key of a"
                    + " login's client, which signs for its login alone" : ""));
        }
    }

    /**
     * Checks, before a request is signed, that the key a signer's argument names may sign a request to its origin.
     *
     * @param key the name of the key
     * @param url the URL of the request
     * @throws ExecutionException when it may not; the message names the key and the origin
     */
    public void requireSigns(String key, String url) {
        Origin origin = Origin.of(url);
        if (origin == null || !origins.getOrDefault(key, Set.of()).contains(origin)) {
            throw new ExecutionException("The key " + key + " may not sign a request to "
                    + (origin == null ? "a URL that has no origin" : origin.toString()));
        }
    }

    /**
     * Checks, before a request is sent, that every secret it reads may go to its origin.
     *
     * @param secrets the names of the secrets the request reads: in its URL, its headers and its body
     * @param url     the URL of the request
     * @throws ExecutionException when one may not; the message names the secret and the origin, never a value
     */
    public void requireBound(Collection<String> secrets, String url) {
        if (secrets.isEmpty()) {
            return;
        }
        Origin origin = Origin.of(url);
        for (String secret : secrets) {
            if (origin == null || !origins.getOrDefault(secret, Set.of()).contains(origin)) {
                throw new ExecutionException("The secret " + secret + " may not go to "
                        + (origin == null ? "a URL that has no origin" : origin.toString()));
            }
        }
    }

    /**
     * Whether every secret a part of a request reads may go to an origin, as {@link #requireBound} checks it, without
     * failing: a redirect leaves out what may not go to its origin.
     *
     * @param secrets the names of the secrets
     * @param url     the URL
     * @return {@code true} when every one may, or there is none
     */
    public boolean mayGo(Collection<String> secrets, String url) {
        if (secrets.isEmpty()) {
            return true;
        }
        Origin origin = Origin.of(url);
        return origin != null && secrets.stream().allMatch(secret -> origins.getOrDefault(secret, Set.of())
                .contains(origin));
    }

    /**
     * Appends the text of a secret a specification reads as a value ({@code secret 'name'}), which must be bound to
     * origins.
     *
     * @param name the name of the secret
     * @param text the text it is appended to
     * @throws EvaluationException when it is bound to no origin, or cannot be read
     */
    @Override
    public void append(String name, WipedText text) {
        if (!origins.containsKey(name)) {
            throw new EvaluationException("The secret '" + name + "' is bound to no origin (" + CREDENTIALS_PREFIX
                    + name + ORIGINS_SUFFIX + ")");
        }
        withSecret(name, secret -> secret.withChars(chars -> {
            text.append(chars);
            return null;
        }));
    }

    /**
     * The secret a journey's {@code type} types, which must be bound to origins: read once into guarded memory, given
     * to the browser session with a workspace of guarded memory, and going only to the origins it is bound to. The
     * caller closes it when the step ends.
     *
     * @param name the name of the secret
     * @return the secret, to close
     * @throws EvaluationException when it is bound to no origin, or cannot be read; the message names it, never its
     *                             value
     */
    public TypedSecret typing(String name) {
        Set<Origin> bound = origins.get(name);
        if (bound == null) {
            throw new EvaluationException("The secret '" + name + "' is bound to no origin (" + CREDENTIALS_PREFIX
                    + name + ORIGINS_SUFFIX + ")");
        }
        Secret secret = reading(name, () -> client().read(name));
        return new TypedSecret(secret, secretsConfiguration, origin -> bound.contains(Origin.of(origin.toString())));
    }

    /**
     * A login's credential ({@code client secret "name"}, {@code refresh token "name"}), which is bound to issuers and
     * checked against them before the run starts: a copy in guarded memory, which the caller reads inside its callbacks
     * and closes. It is read as UTF-8 once here, so a value that is not fails as a secret that cannot be read does; a
     * later callback of the caller reads the same bytes, so its failure is not translated.
     *
     * @param name the name of the credential
     * @return the secret, which the caller closes
     * @throws EvaluationException when it cannot be read
     */
    public Secret open(String name) {
        return reading(name, () -> {
            Secret secret = client().read(name);
            try {
                secret.withChars(_ -> null);
            } catch (RuntimeException e) {
                secret.close();
                throw e;
            }
            return secret;
        });
    }

    /**
     * Writes a new version of a login's credential, a refresh token the issuer rotated: the text is copied into guarded
     * memory, and the array of it wiped, before the secrets provider is given it.
     *
     * @param name  the name of the credential
     * @param value the new value
     * @throws EvaluationException when it cannot be written: the provider cannot write, or failed; the message names
     *                             the credential, never a value
     */
    public void write(String name, String value) {
        char[] chars = value.toCharArray();
        try (SecretMemory memory = SecretMemory.create(secretsConfiguration);
             Secret secret = memory.fromChars(chars)) {
            client().addVersion(name, secret);
        } catch (UnsupportedOperationException _) {
            throw new EvaluationException("The worker's secrets provider cannot write the secret '" + name + "'");
        } catch (SecretManagerException | IllegalArgumentException | IllegalStateException e) {
            throw new EvaluationException("The secret '" + name + "' cannot be written to the worker's secrets"
                    + " provider: " + e.getClass().getSimpleName());
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /**
     * Holds a token only the run has, the refresh token an issuer gave a login of the authorization code grant: the
     * text is copied into guarded memory of its own, and the array of it wiped. It is never written to the secrets
     * provider.
     *
     * @param value the token
     * @return the token held, which the caller closes
     * @throws EvaluationException when guarded memory cannot hold it; the message never shows the value
     */
    public HeldToken hold(String value) {
        char[] chars = value.toCharArray();
        SecretMemory memory = SecretMemory.create(secretsConfiguration);
        try {
            return new HeldToken(memory, memory.fromChars(chars));
        } catch (RuntimeException e) {
            memory.close();
            throw new EvaluationException("A token cannot be held in guarded memory: " + e.getClass().getSimpleName());
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    /**
     * Checks that the secrets provider can write a login's credential, a refresh token it will rotate: the version it
     * holds is written back as a new version, from guarded memory, so the value never reaches the heap. A provider that
     * cannot write, or fails, refuses the run before anything is sent. It is proved once a process for each provider
     * and name, at the first run that holds the refresh token; a later run writes no version for it. A check in the
     * secrets client of whether a provider can write would replace this write.
     *
     * @param name the name of the credential
     * @throws EvaluationException when it cannot be read or written; the message names it, never its value
     */
    public void requireWritable(String name) {
        String proven = provider() + "\n" + name;
        if (WRITABLE.contains(proven)) {
            return;
        }
        try {
            withSecret(name, secret -> client().addVersion(name, secret));
        } catch (UnsupportedOperationException _) {
            throw new EvaluationException("The worker's secrets provider cannot write the secret '" + name + "'");
        }
        WRITABLE.add(proven);
    }

    // the provider and its keys, which say which store a secret is in; dc's configuration holds no secret value
    private String provider() {
        return new TreeMap<>(secretsConfiguration).toString();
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
        return reading(name, () -> {
            try (Secret secret = client().read(name)) {
                return action.apply(secret);
            }
        });
    }

    // a read of a secret, whose failure names the secret and the class of what failed, never a value
    private static <R> R reading(String name, Supplier<R> read) {
        try {
            return read.get();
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
        return "CredentialStore[issuers=" + bindings.keySet() + ", origins=" + origins.keySet() + "]";
    }
}
