package io.descoped.dc.test.server;

import io.descoped.config.DynamicConfiguration;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Phaser;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestServerTest {

    @Test
    void testServer() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.server.host", "0.0.0.0")
                .value("data.collector.server.cors.allow.origin", ".*")
                .value("data.collector.server.cors.allow.headers", "Content-Type,Authorization")
                .value("data.collector.server.cors.allow.methods", "POST,GET,PUT,DELETE,HEAD")
                .value("data.collector.server.cors.allow.credentials", "false")
                .value("data.collector.server.cors.allow.max-age", "PT15M")
                .build();

        Phaser phaser = new Phaser(1);
        TestServer testServer = new TestServer(configuration, 0);
        testServer.start();

        assertEquals("0.0.0.0", testServer.getTestServerHost());
        assertTrue(testServer.getTestServerServicePort() > 0, "the port the server is bound to");

        assertDoesNotThrow(() -> {
            assertEquals(String.format("http://0.0.0.0:%s", testServer.getTestServerServicePort()), testServer.testURL(""));
        });

        assertEquals(configuration, testServer.getConfiguration());
        assertNotNull(testServer.getApplication());

        phaser.awaitAdvance(1);
        testServer.stop();
        phaser.arrive();
    }

    @Test
    void testTestServerException() {
        assertThrows(TestServerException.class, () -> {
            throw new TestServerException("Error message");
        });
        TestServerException exception = new TestServerException(new RuntimeException());
        assertThrows(TestServerException.class, () -> {
            throw exception;
        });
    }
}
