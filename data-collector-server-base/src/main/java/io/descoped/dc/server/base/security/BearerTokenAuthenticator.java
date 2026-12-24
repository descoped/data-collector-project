package io.descoped.dc.server.base.security;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.base.spi.Authenticator;
import io.descoped.safe.Secret;
import io.descoped.safe.crypto.Sha256;
import io.descoped.secrets.api.SecretManagerClient;
import io.descoped.secrets.api.SecretNotFoundException;
import io.descoped.service.provider.api.ProviderException;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The built-in authenticator, {@code bearer}: a request is authenticated when its {@code Authorization} header is
 * {@code Bearer <token>} with the server's token, at least {@value #MINIMUM_TOKEN_LENGTH} bytes.
 * <p>
 * The token is a secret, never a value of the configuration: {@value #SECRET_KEY} names it, and it is read with the
 * secrets client of the provider {@code data.collector.server.authentication.secrets.provider} names, configured with its keys under
 * {@code data.collector.server.authentication.secrets.} (and its guarded memory under {@code data.collector.server.authentication.safe.}), as the content
 * keys are. One final line break after the token, which a file often ends with, is left out. Only the token's SHA-256
 * digest is kept, made in place in guarded memory, and the secret is closed at once. A request's token is compared by
 * its digest, in constant time.
 */
public class BearerTokenAuthenticator implements Authenticator {

    /**
     * The configuration key that names the token's secret.
     */
    public static final String SECRET_KEY = "data.collector.server.authentication.bearer.secret";

    /**
     * The shortest token the server starts with: {@code openssl rand -hex 16} gives 32 characters.
     */
    public static final int MINIMUM_TOKEN_LENGTH = 32;

    private static final String SECRETS = "data.collector.server.authentication.secrets.";
    private static final String MEMORY = "data.collector.server.authentication.safe.";
    private static final String SCHEME = "Bearer ";

    private byte[] tokenDigest;

    /**
     * Creates the provider; {@link #initialize(DynamicConfiguration)} reads the token.
     */
    public BearerTokenAuthenticator() {
        // the token is read by initialize
    }

    @Override
    public String name() {
        return "bearer";
    }

    @Override
    public void initialize(DynamicConfiguration configuration) {
        tokenDigest = tokenDigest(configuration);
    }

    /**
     * The SHA-256 digest of the server's token, read from the secret {@value #SECRET_KEY} names.
     *
     * @param configuration the server's configuration
     * @return the digest
     * @throws IllegalStateException if no secret is named, no secrets provider has the name configured, the secret
     *                               is not found, or the token is shorter than {@value #MINIMUM_TOKEN_LENGTH} bytes;
     *                               the message names keys and the secret's name, never the token
     */
    protected byte[] tokenDigest(DynamicConfiguration configuration) {
        String name = configuration.find(SECRET_KEY).map(String::strip).filter(value -> !value.isEmpty())
                .orElseThrow(() -> new IllegalStateException(SECRET_KEY + " is not set: every endpoint requires"
                        + " authentication with a token the secrets client reads"));
        try (SecretManagerClient secrets = client(configuration); Secret token = read(secrets, name)) {
            return token.withSegment(segment -> {
                MemorySegment value = withoutFinalLineBreak(segment);
                if (value.byteSize() < MINIMUM_TOKEN_LENGTH) {
                    throw new IllegalStateException("The token " + SECRET_KEY + " names is shorter than "
                            + MINIMUM_TOKEN_LENGTH + " bytes");
                }
                byte[] digest = new byte[Sha256.LENGTH];
                Sha256.digest(value, MemorySegment.ofArray(digest));
                return digest;
            });
        }
    }

    @Override
    public boolean authenticate(HttpServerExchange exchange) {
        String authorization = exchange.getRequestHeaders().getFirst(Headers.AUTHORIZATION);
        if (tokenDigest == null || authorization == null
                || !authorization.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
            return false;
        }
        return MessageDigest.isEqual(digest(authorization.substring(SCHEME.length()).trim()), tokenDigest);
    }

    @Override
    public String challenge() {
        return "Bearer realm=\"data-collector\"";
    }

    /**
     * The SHA-256 digest of a token as a request gives it.
     *
     * @param token the token
     * @return the digest
     */
    protected static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    // the secrets client of data.collector.server.authentication.secrets.*, with the guarded memory of data.collector.server.authentication.safe.*
    private static SecretManagerClient client(DynamicConfiguration configuration) {
        Map<String, String> secrets = new LinkedHashMap<>();
        configuration.asMap().forEach((key, value) -> {
            if (key.startsWith(SECRETS)) {
                secrets.put("secrets." + key.substring(SECRETS.length()), value);
            } else if (key.startsWith(MEMORY)) {
                secrets.put("safe." + key.substring(MEMORY.length()), value);
            }
        });
        try {
            return SecretManagerClient.create(secrets);
        } catch (ProviderException _) {
            throw new IllegalStateException("No secrets provider has the name in " + SECRETS + "provider, with which "
                    + SECRET_KEY + " is read");
        }
    }

    // a secret that is not found stops the server; the message names the secret, never the token
    private static Secret read(SecretManagerClient secrets, String name) {
        try {
            return secrets.read(name);
        } catch (SecretNotFoundException _) {
            throw new IllegalStateException("The secret " + name + " that " + SECRET_KEY + " names is not found");
        }
    }

    // one final LF or CRLF left out
    private static MemorySegment withoutFinalLineBreak(MemorySegment token) {
        long length = token.byteSize();
        if (length > 0 && token.get(ValueLayout.JAVA_BYTE, length - 1) == '\n') {
            length--;
            if (length > 0 && token.get(ValueLayout.JAVA_BYTE, length - 1) == '\r') {
                length--;
            }
        }
        return token.asSlice(0, length);
    }
}
