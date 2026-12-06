package io.descoped.dc.test.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.security.BearerTokenAuthenticator;
import io.descoped.dc.application.server.UndertowApplication;
import io.descoped.dc.application.ssl.BusinessSSLResourceSupplier;
import io.descoped.dc.application.ssl.SecretManagerSSLResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * A data collector server for tests, on a port of its own on localhost.
 * <p>
 * The test servers of a JVM start from nothing: when the first of them is made, the store of host state under
 * {@code target/test-server} ({@code target/test-server/lmdb/_host-limits}, where the configuration of the tests puts
 * it) is removed, so no block or learned limit of an earlier build holds. The servers after it in the JVM share what
 * it keeps; a test of what outlives a restart gives its servers a directory of its own.
 */
public class TestServer implements TestUriResolver {

    static final Logger LOG = LoggerFactory.getLogger(TestServer.class);

    // the store of host state of the test servers, removed once per JVM
    private static final Path HOST_STATE = Path.of("target", "test-server", "lmdb", "_host-limits");
    private static final AtomicBoolean FIRST = new AtomicBoolean(true);

    private final DynamicConfiguration configuration;

    private final UndertowApplication application;

    private final String authorization;

    /**
     * Creates the server; it is not started.
     *
     * @param configuration         the server's configuration
     * @param testServerServicePort the port, or {@code 0} for a free port that the system chooses when the server starts
     */
    public TestServer(DynamicConfiguration configuration, int testServerServicePort) {
        if (FIRST.getAndSet(false)) {
            removeHostState();
        }
        // the test authenticator with a token of this server's own, unless the configuration names others
        String token = UUID.randomUUID().toString();
        DynamicConfiguration effective = DynamicConfiguration.builder()
                .value("http.authentication.provider", "test")
                .value(BearerTokenAuthenticator.TOKEN_KEY, token)
                .values(configuration.asMap())
                .build();
        this.configuration = configuration;
        this.authorization = "Bearer " + effective.find(BearerTokenAuthenticator.TOKEN_KEY).orElse(token);

        /*
         * The certificate bundle from a secrets provider (data.collector.sslBundle.secrets.provider: any provider of
         * secrets-client the image ships) is read here, so the core does not depend on a secret store. The supplier is
         * wrapped by the BusinessSSLResourceSupplier and passes a BusinessSSLResource to
         * Worker.useBusinessSSLResourceSupplier() in the core module.
         */

        String businessSslResourceProvider = effective.find(SecretManagerSSLResource.PROVIDER_KEY).orElse(null);
        Supplier<SecretManagerSSLResource> sslResourceSupplier = () -> new SecretManagerSSLResource(effective);

        application = UndertowApplication.initializeUndertowApplication(effective, testServerServicePort,
                businessSslResourceProvider != null ? new BusinessSSLResourceSupplier(sslResourceSupplier) : null);
    }

    // removes the store of host state the test servers of an earlier JVM left
    private static void removeHostState() {
        Path directory = HOST_STATE.toAbsolutePath().normalize();
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The store of host state of the test servers cannot be removed: "
                    + directory, e);
        }
    }

    /**
     * Creates a server on a free port, which the system chooses when the server starts.
     *
     * @param configuration the server's configuration
     * @return the server, not started
     */
    public static TestServer create(DynamicConfiguration configuration) {
        return new TestServer(configuration, 0);
    }

    /**
     * Starts the server.
     */
    public void start() {
        application.start();
    }

    /**
     * Stops the server.
     */
    public void stop() {
        application.stop();
    }

    /**
     * The server's host.
     *
     * @return the host
     */
    public String getTestServerHost() {
        return application.getHost();
    }

    /**
     * The server's port: once it is started, the port it is bound to; before that, {@code 0} for a server created on
     * port 0.
     *
     * @return the port
     */
    public int getTestServerServicePort() {
        return application.getPort();
    }

    @Override
    public Optional<String> authorization() {
        return Optional.of(authorization);
    }

    @Override
    public String testURL(String uri) {
        // as URL(protocol, host, port, file).toExternalForm() wrote it: the path is not parsed, since it may hold
        // ${...} placeholders
        String host = application.getHost();
        if (host.indexOf(':') >= 0 && !host.startsWith("[")) {
            host = "[" + host + "]";
        }
        return "http://" + host + ":" + application.getPort() + uri;
    }

    /**
     * The server's configuration.
     *
     * @return the configuration
     */
    public DynamicConfiguration getConfiguration() {
        return configuration;
    }

    /**
     * The application the server runs.
     *
     * @return the application
     */
    public UndertowApplication getApplication() {
        return application;
    }

}
