package io.descoped.dc.core.executor;

import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Unit tests of the Worker: its builder, the client it makes and closes. The runs that pinned the health monitor are
 * written as text in RunHealthPinsTest; a worker built from nodes is WorkerOldEngineTest's.
 */
@ExtendWith(TestServerExtension.class)
class WorkerTest {

    static final String EVENTS = "/api/events?position=1&pageSize=1";

    @Inject
    TestServer testServer;

    Specification specification(String path) {
        return TextModels.read("""
                specification test "page" {
                  topic "topic"

                  get page "%s" {
                    accept 200..299
                  }
                }
                """.formatted(testServer.testURL(path)));
    }

    @Test
    void thatBuilderAppliesHttpAndThreadConfiguration() {
        Worker worker = Worker.newBuilder()
                .specification(specification(EVENTS))
                .configuration(Map.of(
                        "data.collector.http.version", "http_1_1",
                        "data.collector.http.followRedirects", "normal",
                        "data.collector.worker.threads", "2"))
                .printConfiguration()
                .build();

        Client client = worker.context().services().get(Client.class);
        assertEquals(Client.Version.HTTP_1_1, client.version());
        assertEquals("test", worker.getSpecificationId());
    }

    // the client is the worker's own, so the run closes it: its threads and connections do not outlive the worker
    @Test
    void thatTheRunClosesTheWorkersClient() throws InterruptedException {
        Worker worker = Worker.newBuilder()
                .specification(specification(EVENTS))
                .build();
        java.net.http.HttpClient httpClient = (java.net.http.HttpClient) worker.context().services().get(Client.class).getDelegate();
        assertFalse(httpClient.isTerminated());

        worker.run();

        assertTrue(httpClient.awaitTermination(java.time.Duration.ofSeconds(20)), "the client is closed when the run ends");
    }

    @Test
    void thatBuilderNeedsASpecification() {
        Worker.WorkerBuilder builder = Worker.newBuilder();
        assertThrows(IllegalStateException.class, builder::build);
    }
}
