package io.descoped.dc.test.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.security.BearerTokenAuthenticator;

/**
 * The test server's authenticator, {@code test}: a bearer token as {@link BearerTokenAuthenticator} checks it for every
 * endpoint, made up by the test server and given in {@value #TOKEN_KEY}, so no test needs a secrets provider for it.
 */
public class TestAuthenticator extends BearerTokenAuthenticator {

    /**
     * The configuration key of the test server's made-up token.
     */
    public static final String TOKEN_KEY = "test.server.token";

    /**
     * Creates the provider.
     */
    public TestAuthenticator() {
        // the token is read by initialize
    }

    @Override
    public String name() {
        return "test";
    }

    @Override
    protected byte[] tokenDigest(DynamicConfiguration configuration) {
        return digest(configuration.find(TOKEN_KEY).orElseThrow(() ->
                new IllegalStateException(TOKEN_KEY + " is not set")));
    }
}
