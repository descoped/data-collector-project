package io.descoped.dc.core.executor;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Unit tests of the Worker: its builder, the client it makes and closes. The runs that pinned the health monitor are
 * written as text in RunHealthPinsTest.
 */
class WorkerTest {

    static final String EVENTS = "/api/events?position=1&pageSize=1";

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    Specification specification(String path) {
        return TextModels.read("""
                specification test "page" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "topic"

                  get page "%s" {
                    accept 200..299
                  }
                }
                """.formatted(EventFeed.url(feed, path)));
    }

    @Test
    void thatBuilderAppliesHttpAndThreadConfiguration() {
        Worker worker = Worker.newBuilder()
                .specification(specification(EVENTS))
                .configuration(Map.of(
                        "data.collector.http.version", "http_1_1",
                        "data.collector.worker.threads", "2"))
                .printConfiguration()
                .build();

        Client client = worker.services().get(Client.class);
        assertEquals(Client.Version.HTTP_1_1, client.version());
        assertEquals("test", worker.getSpecificationId());
    }

    // without a content store setting the worker keeps nothing, unless the caller names a provider of the rawdata client
    @Test
    void thatAWorkerWithoutAContentStoreKeepsNothingUnlessAProviderIsNamed() throws InterruptedException {
        assertFalse(kept(Map.of()));
        assertTrue(kept(Map.of("rawdata.client.provider", "memory")));
    }

    private boolean kept(Map<String, String> configuration) throws InterruptedException {
        Worker worker = Worker.newBuilder().specification(specification(EVENTS)).configuration(configuration).build();
        try (ContentStore store = worker.services().get(ContentStore.class)) {
            store.addPaginationDocument("topic", "1", null, null, "record", new byte[]{1}, null);
            return store.last("topic-pages", _ -> {
            });
        }
    }

    // the client is the worker's own, so the run closes it: its threads and connections do not outlive the worker
    @Test
    void thatTheRunClosesTheWorkersClient() throws InterruptedException {
        Worker worker = Worker.newBuilder()
                .specification(specification(EVENTS))
                .build();
        java.net.http.HttpClient httpClient = (java.net.http.HttpClient) worker.services().get(Client.class).getDelegate();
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
