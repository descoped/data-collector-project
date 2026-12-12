package io.descoped.dc.test.server;

import io.descoped.dc.test.client.TestClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@ExtendWith(TestServerExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class TestServerExtensionTest {

    @Inject
    TestClient testClient;

    @Inject
    TestServer testServer;

    // the server runs on the test configuration
    @Test
    void thatTheServerHasTheTestConfiguration() {
        assertNotNull(testClient);
        assertEquals("127.0.0.1", testServer.getConfiguration().find("data.collector.server.host").orElseThrow());
        // both include every system property, and the JDK sets some while it runs (sun.nio.ch.bugLevel); the rest
        // is compared
        assertEquals(withoutSystemProperties(TestServerFactory.configuration().asMap()),
                withoutSystemProperties(testServer.getConfiguration().asMap()));
    }

    @Test
    void testTestServerAndClientParameters(TestServer server, TestClient client) {
        assertEquals(testServer, server);
        assertEquals(testClient, client);
    }

    private static Map<String, String> withoutSystemProperties(Map<String, String> configuration) {
        Map<String, String> result = new TreeMap<>(configuration);
        result.keySet().removeAll(System.getProperties().stringPropertyNames());
        return result;
    }
}
