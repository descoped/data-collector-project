package io.descoped.dc.test.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.base.Configurations;
import io.descoped.dc.test.client.TestClient;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Makes the test server that every test class with {@link TestServerExtension} shares in a JVM, and tells which one
 * runs. Its configuration is the server's defaults, on the loopback address, with its LMDB under
 * {@code target/test-server}, then the module's {@code application-test.properties}, the system properties and the
 * environment variables that start with {@code DC_}.
 */
public class TestServerFactory {

    private static final TestServerFactory INSTANCE = new TestServerFactory();

    // the server the extension started, and its client
    private final AtomicReference<TestServerExtension.TestServerResource> current = new AtomicReference<>();

    private TestServerFactory() {
    }

    /**
     * The factory of the JVM.
     *
     * @return the factory
     */
    public static TestServerFactory instance() {
        return INSTANCE;
    }

    /**
     * The configuration of the test server.
     *
     * @return the configuration
     */
    static DynamicConfiguration configuration() {
        // the test server listens on the loopback address only: bound to 0.0.0.0, it could share its port with another
        // process on 127.0.0.1, which on macOS then gets the test's requests (core's defaults say 0.0.0.0)
        // the server's LMDB (the integrity check's indexes, the store of host state) under target, not in the module
        return DynamicConfiguration.builder()
                .source(Configurations.propertiesResource("application-defaults.properties"))
                .value("data.collector.server.host", "127.0.0.1")
                .value("data.collector.integrityCheck.database.location", "./target/test-server")
                .source(Configurations.propertiesResource("application-test.properties"))
                .source(Configurations.systemProperties())
                .source(Configurations.environment("DC_"))
                .build();
    }

    // a new server on the test configuration, on a port the system chooses; it is not started
    TestServer newServer() {
        return new TestServer(configuration(), 0);
    }

    void setCurrentTestServerResource(TestServerExtension.TestServerResource testServerResource) {
        current.set(testServerResource);
    }

    /**
     * The server the extension started.
     *
     * @return the server
     * @throws IllegalStateException when no server is started yet
     */
    public TestServer currentServer() {
        return resource().getServer();
    }

    /**
     * The client of the server the extension started.
     *
     * @return the client
     * @throws IllegalStateException when no server is started yet
     */
    public TestClient currentClient() {
        return resource().getClient();
    }

    private TestServerExtension.TestServerResource resource() {
        TestServerExtension.TestServerResource resource = current.get();
        if (resource == null) {
            throw new IllegalStateException("The test server has yet NOT been created!");
        }
        return resource;
    }
}
