package io.descoped.dc.test.server;

import io.descoped.dc.test.client.TestClient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@ExtendWith(TestServerExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
public class TestServerExtensionBeforeAllAndEachTest {

    @Inject
    TestClient testClient;

    @Inject
    TestServer testServer;

    @BeforeAll
    static void beforeAll() {
        assertNotNull(TestServerFactory.instance().currentServer());
        assertNotNull(TestServerFactory.instance().currentClient());
    }

    @BeforeEach
    void beforeEach() {
        assertInjectedAreCurrent();
    }

    @Test
    void testContainerScoped() {
        assertInjectedAreCurrent();
    }

    // the server and client injected into the test are the factory's current ones
    private void assertInjectedAreCurrent() {
        assertEquals(testServer, TestServerFactory.instance().currentServer());
        assertEquals(testClient, TestServerFactory.instance().currentClient());
    }
}
