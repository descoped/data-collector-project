package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A worker's health is built from the engine's events alone. The events of the pinned health run (WorkerHealthPinTest)
 * are recorded beside its live monitor; a fresh monitor, told the recorded events and nothing else, without an engine,
 * gives the same health output as the live one, and that output is the pinned one. Two workers that run at once each
 * have a monitor that hears its own worker's events only.
 */
@ExtendWith(TestServerExtension.class)
class WorkerHealthEventsTest {

    // the values a snapshot computes from the time it is taken
    static final String DURATION = "duration";
    static final String REQUEST_INFO = "request-info";
    static final String REQUESTS_PER_SECOND = "avg-requests-per-second";

    @Inject
    TestServer testServer;

    // a worker's health resource and the recorder of its events
    record Observed(AtomicReference<HealthWorkerResource> health, WorkerEventsRecorder recorder) {

        Observed() {
            this(new AtomicReference<>(), new WorkerEventsRecorder());
        }

        UUID workerId() {
            return UUID.fromString(rendered(health.get()).get("worker-id").asText());
        }

        // the monitor is added to the engine observers when the worker starts and removed when it finishes, as the
        // server does it; the recorder is added before the run, and is told the worker's id when it starts
        WorkerObserver workerObserver(HealthContentStreamMonitor contentStreamMonitor) {
            return new WorkerObserver(observable -> {
                recorder.workerId(observable.workerId());
                health.set(new HealthWorkerResource(observable.workerId(), contentStreamMonitor));
                EngineObservers.instance().add(health.get().getMonitor());
            }, (observable, status) -> EngineObservers.instance().remove(health.get().getMonitor()));
        }

        // a fresh resource of the same worker, told the recorded events
        HealthWorkerResource rebuilt(HealthContentStreamMonitor contentStreamMonitor) {
            HealthWorkerResource rebuilt = new HealthWorkerResource(workerId(), contentStreamMonitor);
            recorder.replay(rebuilt.getMonitor());
            return rebuilt;
        }
    }

    static ObjectNode rendered(HealthWorkerResource resource) {
        return JsonParser.createJsonParser().mapper().convertValue(resource.resource(), ObjectNode.class);
    }

    // the rendered resource without the values a snapshot computes from the time it is taken
    static ObjectNode timeless(HealthWorkerResource resource) {
        ObjectNode node = rendered(resource);
        node.remove(DURATION);
        ((ObjectNode) node.get(REQUEST_INFO)).remove(REQUESTS_PER_SECOND);
        return node;
    }

    // the leaves of the rendered resource as WorkerHealthPinTest writes them
    static String pinned(HealthWorkerResource resource) {
        TreeMap<String, String> leaves = new TreeMap<>();
        WorkerHealthPinTest.leaves("", JsonParser.createJsonParser().mapper().valueToTree(resource.resource()), leaves);
        StringBuilder text = new StringBuilder();
        leaves.forEach((path, value) -> text.append(path).append(" = ").append(value).append('\n'));
        return text.toString();
    }

    @Test
    @Timeout(60)
    void thatTheHealthOfThePinnedRunIsRebuiltFromItsEventsAlone() throws Exception {
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.example.test", RecordedSourceTest.RECORDING));
        Observed observed = new Observed();
        EngineObservers.instance().add(observed.recorder());
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(RecordedSourceTest.specification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(observed.workerObserver(contentStore.monitor()))
                    .build()
                    .run();

            assertNotNull(observed.health().get(), "the start observer made the resource");
            HealthWorkerResource live = observed.health().get();
            HealthWorkerResource rebuilt = observed.rebuilt(contentStore.monitor());

            assertEquals(timeless(live), timeless(rebuilt));
            assertEquals(Files.readString(WorkerHealthPinTest.GOLDEN, StandardCharsets.UTF_8), pinned(rebuilt));
        } finally {
            EngineObservers.instance().remove(observed.recorder());
        }
    }

    // a document is refused on each attempt, and the run fails after its retries
    @Test
    @Timeout(60)
    void thatTheHealthOfARunThatFailsShowsTheFailureAndTheFailedAttempts() {
        RecordedSource.reset(OldEngineOnlyPinsTest.RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.request.napOnRetryInMillis", "0",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, OldEngineOnlyPinsTest.ORIGIN, OldEngineOnlyPinsTest.RECORDING));
        Observed observed = new Observed();
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(OldEngineOnlyPinsTest.pages(OldEngineOnlyPinsTest.FAILURE, "health-of-a-failure", false))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(observed.workerObserver(contentStore.monitor()))
                    .build();
            assertThrows(RuntimeException.class, worker::run);

            ObjectNode health = rendered(observed.health().get());
            assertEquals("FAILED", health.get("status").asText());
            assertNotNull(health.get("ended"), "the run's end");
            assertTrue(health.get("failure-cause").asText().contains("HttpErrorException"), "the failure, with its cause");
            assertTrue(health.get("thread-dump").isObject(), "the threads when the run failed");
            assertEquals(3, health.at("/request-info/retry-on-failure-count").asInt(), "the refused document's attempts");
            assertTrue(health.at("/request-info/request-count").asInt() > 0, "the requests that completed");
        }
    }

    // pages of ten events from the mock server's event list, up to a position
    SpecificationBuilder events(String id, int stopAt) {
        return Specification.start(id, id, "page-loop")
                .configure(context()
                        .topic(id)
                        .header("accept", "application/xml")
                        .variable("baseURL", testServer.testURL(""))
                        .variable("nextPosition", "1"))
                .function(paginate("page-loop")
                        .variable("fromPosition", "${nextPosition}")
                        .addPageContent("fromPosition")
                        .iterate(execute("page"))
                        .prefetchThreshold(5)
                        .until(whenVariableIsNull("nextPosition")))
                .function(get("page")
                        .url("${baseURL}/api/events?position=${fromPosition}&pageSize=10&stopAt=" + stopAt)
                        .validate(status().successRange(200, 299).failRange(300, 599))
                        .pipe(sequence(xpath("/feed/entry")).expected(xpath("/entry/id")))
                        .pipe(nextPage().output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*")))
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}")))
                        .returnVariables("nextPosition"));
    }

    CompletableFuture<ExecutionContext> runAsync(Observed observed, SpecificationBuilder specification) {
        return Worker.newBuilder()
                .specification(specification)
                .configuration(Map.of("content.stream.connector", "discarding"))
                .workerObserver(observed.workerObserver(null))
                .build()
                .runAsync();
    }

    @Test
    @Timeout(60)
    void thatTwoWorkersThatRunAtOnceEachHaveTheHealthOfTheirOwnEvents() {
        Observed first = new Observed();
        Observed second = new Observed();
        EngineObservers.instance().add(first.recorder());
        EngineObservers.instance().add(second.recorder());
        try {
            CompletableFuture.allOf(runAsync(first, events("health-first", 20)), runAsync(second, events("health-second", 50))).join();
        } finally {
            EngineObservers.instance().remove(first.recorder());
            EngineObservers.instance().remove(second.recorder());
        }

        JsonNode firstHealth = timeless(first.health().get());
        JsonNode secondHealth = timeless(second.health().get());
        assertEquals("health-first", firstHealth.get("name").asText());
        assertEquals("health-second", secondHealth.get("name").asText());
        assertEquals(20, firstHealth.at("/request-info/expected-count").asInt(), firstHealth.toString());
        assertEquals(20, firstHealth.at("/request-info/completed-count").asInt(), firstHealth.toString());
        assertEquals(50, secondHealth.at("/request-info/expected-count").asInt(), secondHealth.toString());
        assertEquals(50, secondHealth.at("/request-info/completed-count").asInt(), secondHealth.toString());
        assertNotEquals(firstHealth.at("/request-info/request-count"), secondHealth.at("/request-info/request-count"));

        // each one's health is what its own events tell
        assertEquals(firstHealth, timeless(first.rebuilt(null)));
        assertEquals(secondHealth, timeless(second.rebuilt(null)));
    }
}
