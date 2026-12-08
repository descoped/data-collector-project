package io.descoped.dc.test.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.security.BearerTokenAuthenticator;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.simulator.Simulator;
import io.undertow.server.HttpServerExchange;

/**
 * The test server's authenticator, {@code test}: a bearer token as {@link BearerTokenAuthenticator} checks it for the
 * data collector's endpoints, made up by the test server and given in {@value #TOKEN_KEY}, so no test needs a secrets
 * provider for it, while the mock source under {@code /api} and the recorded and simulated sources under
 * {@code /recorded} and {@code /simulated} are open, because they stand in for the services a specification reads, which have their own security.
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

    @Override
    public boolean authenticate(HttpServerExchange exchange) {
        String path = exchange.getRequestPath();
        return "/api".equals(path) || path.startsWith("/api/") || path.startsWith(RecordedSource.CONTEXT_PATH + "/")
                || path.startsWith(Simulator.CONTEXT_PATH + "/")
                || super.authenticate(exchange);
    }
}
