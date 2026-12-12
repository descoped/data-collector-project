package io.descoped.dc.test.server;

import io.descoped.dc.test.client.TestClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

// a second class with the extension, which gets the server the first one started
@ExtendWith(TestServerExtension.class)
class CaseTwoTest {

    @Inject
    TestClient client;

    @Test
    void thatExtensionIsInvoked() {
        assertNotNull(client);
        assertSame(client, TestServerFactory.instance().currentClient());
    }
}
