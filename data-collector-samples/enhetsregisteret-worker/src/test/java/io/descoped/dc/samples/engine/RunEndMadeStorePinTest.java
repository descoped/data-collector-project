package io.descoped.dc.samples.engine;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * Pins of what a run does with a content store it makes itself (a worker built without one), on the engine as it is:
 * the store is made when the worker is built; at the end of the run the topic's unpublished content is discarded, the
 * topic and its page topic are closed, then the store, and the worker observers hear the end last; the same when the
 * run fails. With keepContentStoreOpenOnWorkerCompletion the topics and the store stay open. RunEndPinsTest (core)
 * pins the order for a store given to the worker, and where the pool and the HTTP client stop in it.
 *
 * The store is the provider "recording" (RecordingContentStoreInitializer), registered in this module's test
 * resources: a worker makes its store through the service loader, which in core's tests (patched into its named
 * module) does not read META-INF/services.
 */
class RunEndMadeStorePinTest {

    static final String TOPIC = EngineEventsPinTest.TOPIC;
    static final String PRODUCER = "producer ";
    static final String CLOSE_TOPIC = "closeTopic ";
    static final String DISCARD = "discard ";
    static final String MADE = "made";
    static final String PAGES_TOPIC = TOPIC + "-pages";

    @BeforeEach
    void reset() {
        RecordingContentStoreInitializer.CALLS.clear();
    }

    static Worker worker(PinSource source, String path, boolean keepContentStoreOpen) {
        Map<String, String> configuration = EngineEventsPinTest.configuration(source, "recording");
        return Worker.newBuilder()
                .specification(EngineEventsPinTest.pages(path))
                .configuration(configuration)
                .keepContentStoreOpenOnWorkerCompletion(keepContentStoreOpen)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, status) -> RecordingContentStoreInitializer.CALLS.add("finish " + status)))
                .build();
    }

    @Test
    @Timeout(60)
    void thatARunClosesTheStoreItMadeAfterItsTopics() {
        try (PinSource source = new PinSource()) {
            worker(source, "/items", false).run();
        }
        assertEquals(List.of(MADE, PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, DISCARD + TOPIC,
                CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + PAGES_TOPIC, "close", "finish COMPLETED"), RecordingContentStoreInitializer.calls());
    }

    @Test
    @Timeout(60)
    void thatAFailedRunClosesTheStoreItMadeAfterItsTopics() {
        try (PinSource source = new PinSource()) {
            Worker worker = worker(source, "/refused/items", false);
            assertThrows(RuntimeException.class, worker::run);
        }
        assertEquals(List.of(MADE, PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, DISCARD + TOPIC,
                CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + PAGES_TOPIC, "close", "finish FAILED"), RecordingContentStoreInitializer.calls());
    }

    @Test
    @Timeout(60)
    void thatARunThatKeepsItsStoreOpenClosesNeitherTheTopicsNorTheStore() {
        try (PinSource source = new PinSource()) {
            worker(source, "/items", true).run();
        }
        assertEquals(List.of(MADE, PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, DISCARD + TOPIC, "finish COMPLETED"),
                RecordingContentStoreInitializer.calls());
    }
}
