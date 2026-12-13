package io.descoped.dc.core.health;

import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * The content stream section of a task's health counts what that task wrote, and nothing of another task of the
 * server: the store is shared, its own monitor counts every write since the server started, and a server ran three
 * Brreg tasks of 2858 entries each, whose sections said 2858, 5716 and 9526 (real-source test plan, D-H1).
 */
class RunContentHealthTest {

    static RunEvent run(UUID worker, String topic) {
        return new RunEvent(new WorkerEvent(worker, "spec", "a specification"), Instant.now(),
                new FunctionEvent(worker, "Feed", "pages"), topic,
                new RunEvent.Settings(Duration.ofSeconds(20), Duration.ofSeconds(15), Map.of("Accept", List.of("application/json")), null, 4, 4));
    }

    static void write(HealthWorkerMonitor monitor, HealthContentStreamMonitor store, String topic, int entries) {
        Observation page = monitor.addingPage(new ContentEvent(topic, 1000));
        store.incrementPaginationDocumentCount();
        page.close();
        for (int i = 0; i < entries; i++) {
            monitor.entryBuffered(new ContentEvent(topic, 100));
            store.incrementEntryBufferCount();
        }
        monitor.documentBuffered(new ContentEvent(topic, 50));
        store.incrementDocumentBufferCount();
        Observation publish = monitor.publishing(new ContentEvent(topic, 0), entries);
        store.addPublishedPositionCount(entries);
        publish.close();
    }

    @Test
    void thatEachTaskCountsItsOwnWritesOnly() {
        HealthContentStreamMonitor store = new HealthContentStreamMonitor(() -> false, () -> 0, () -> 0);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        HealthWorkerMonitor one = new HealthWorkerMonitor(first, store);
        HealthWorkerMonitor two = new HealthWorkerMonitor(second, store);
        one.runStarted(run(first, "a"));
        two.runStarted(run(second, "b"));

        // each hears every content event, as the engine observers tell every observer
        for (HealthWorkerMonitor heard : List.of(one, two)) {
            write(heard, store, "a", 20);
        }
        for (HealthWorkerMonitor heard : List.of(one, two)) {
            write(heard, store, "b", 7);
        }
        Map<String, Object> a = one.build().contentStoreInfo.contentStreamProperties();
        Map<String, Object> b = two.build().contentStoreInfo.contentStreamProperties();

        assertEquals(1L, a.get("page-document-count"));
        assertEquals(1000, a.get("avg-page-document-size-bytes"));
        assertEquals(20L, a.get("page-entry-count"));
        assertEquals(100, a.get("avg-page-entry-size-bytes"));
        assertEquals(1L, a.get("entry-document-count"));
        assertEquals(20L, a.get("published-position-count"));
        assertEquals(1L, b.get("page-document-count"));
        assertEquals(7L, b.get("page-entry-count"));
        assertEquals(7L, b.get("published-position-count"));
        assertEquals(54L, store.build().paginationEntryBufferCount,
                "the store counts every write it is given, which neither task shows");
        assertFalse(a.containsKey("active-position-count"), "what the store holds unpublished is not the task's");
    }

    // a write the store refused is not counted
    @Test
    void thatAFailedWriteIsNotCounted() {
        HealthContentStreamMonitor store = new HealthContentStreamMonitor(() -> false, () -> 0, () -> 0);
        UUID worker = UUID.randomUUID();
        HealthWorkerMonitor monitor = new HealthWorkerMonitor(worker, store);
        monitor.runStarted(run(worker, "a"));
        try (Observation publish = monitor.publishing(new ContentEvent("a", 0), 4)) {
            publish.failed(new IllegalStateException("the store refused"));
        }
        assertEquals(0L, monitor.build().contentStoreInfo.contentStreamProperties().get("published-position-count"));
    }
}
