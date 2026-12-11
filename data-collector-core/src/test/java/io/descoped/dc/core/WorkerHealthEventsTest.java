package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A worker's health is built from the engine's events alone (L3, L4, L8, L9 of the engine inventory). Each test is the
 * text of a specification (EngineCase) against a source it scripts, its runs given their health as the server gives
 * them (EngineCase.Settings#health), and the case listening to the engine with a recorder of the events, as a
 * deployment adds an observer. A fresh health resource of the same worker, told the recorded events and nothing else,
 * without an engine, gives the same health output as the live one: for the run of WorkerHealthPinTest that output is
 * the pinned one. Two workers that run at once each have the health of their own worker's events only.
 */
@ExtendWith(TestServerExtension.class)
class WorkerHealthEventsTest {

    // the values a snapshot computes from the time it is taken
    static final String DURATION = "duration";
    static final String REQUEST_INFO = "request-info";
    static final String REQUESTS_PER_SECOND = "avg-requests-per-second";
    static final String EXPECTED = "/request-info/expected-count";
    static final String COMPLETED = "/request-info/completed-count";
    static final String REQUEST_COUNT = "/request-info/request-count";
    static final String THREAD_DUMP = "thread-dump";
    static final String CONTENT_STREAM = "content-stream";
    static final String LAST_SEEN = "last-seen";
    static final String WRITE_DURATION = "-write-duration-millis";
    static final String FIRST_WORKER = "health-first";
    static final String SECOND_WORKER = "health-second";

    // pages of ten entries from a position up to a last one, under a path of the worker's own; a page names the next
    // position while entries remain
    static final String EVENTS = """
            specification %1$s "%1$s" {
              uses api 1, jq 1
              topic "%1$s"
              parameter nextPosition = "1"

              feed page-loop "https://source.test/%1$s/events?position=${fromPosition}&pageSize=10&stopAt=%2$d" {
                start fromPosition = "${nextPosition}"
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next fromPosition = jq '.next'
              }
            }
            """;

    @Inject
    TestServer testServer;

    static ObjectNode rendered(HealthWorkerResource resource) {
        return WorkerHealthPinTest.rendered(resource);
    }

    // the rendered resource without the values a snapshot computes from the time it is taken, nor those of when the
    // content store's writes were heard: their time and how long they took
    static ObjectNode timeless(HealthWorkerResource resource) {
        ObjectNode node = rendered(resource);
        node.remove(DURATION);
        ((ObjectNode) node.get(REQUEST_INFO)).remove(REQUESTS_PER_SECOND);
        ObjectNode content = (ObjectNode) node.get(CONTENT_STREAM);
        if (content != null) {
            content.remove(LAST_SEEN);
            content.properties().stream().map(Map.Entry::getKey)
                    .filter(name -> name.endsWith(WRITE_DURATION))
                    .toList().forEach(content::remove);
        }
        return node;
    }

    static UUID workerId(HealthWorkerResource resource) {
        return UUID.fromString(rendered(resource).get("worker-id").asText());
    }

    // a fresh resource of the same worker, on the same store's monitor, told every recorded event
    static HealthWorkerResource rebuilt(EngineCase engineCase, Run run, WorkerEventsRecorder recorder) {
        HealthWorkerResource rebuilt = new HealthWorkerResource(workerId(engineCase.health(run)), engineCase.store().monitor());
        recorder.replay(rebuilt.getMonitor());
        return rebuilt;
    }

    // a case whose runs have their health, listening with a recorder
    EngineCase recorded(WorkerEventsRecorder recorder) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().health();
        engineCase.listen(recorder);
        return engineCase;
    }

    @Test
    @Timeout(60)
    void thatTheHealthOfThePinnedRunIsRebuiltFromItsEventsAlone() throws Exception {
        WorkerEventsRecorder recorder = new WorkerEventsRecorder();
        try (EngineCase engineCase = recorded(recorder)) {
            engineCase.source().script(WorkerHealthPinTest::pages);
            engineCase.settings().readAhead(5);
            Run run = engineCase.start(WorkerHealthPinTest.SPECIFICATION);
            assertEquals(RunStatus.COMPLETED, run.awaitEnd().status());

            HealthWorkerResource live = engineCase.health(run);
            assertNotNull(live, "the run has its health");
            HealthWorkerResource rebuilt = rebuilt(engineCase, run, recorder);

            assertEquals(timeless(live), timeless(rebuilt));
            assertEquals(Files.readString(WorkerHealthPinTest.GOLDEN, StandardCharsets.UTF_8), WorkerHealthPinTest.pinned(rebuilt));
        }
    }

    // L4, L8: the document of 1002 is refused on each of its three attempts, and the run fails. The health has the
    // status, the end, the failure the run threw with its causes, and the threads when it failed; each failed attempt
    // is counted, and each request step once, after its attempts, also the one whose attempts all failed. A step is
    // counted when its attempts end: the documents asked while 1002 was tried again (read-ahead 1) are counted when
    // their answer came before the run failed, and not when the failure cancelled them, which is a matter of time
    @Test
    @Timeout(60)
    void thatTheHealthOfARunThatFailsShowsTheFailureAndTheFailedAttempts() throws Exception {
        WorkerEventsRecorder recorder = new WorkerEventsRecorder();
        try (EngineCase engineCase = recorded(recorder)) {
            engineCase.source().script(request -> EngineEdgePinsTest.pages(request, 3));
            engineCase.settings().readAhead(1);
            Run run = engineCase.start(EngineEdgePinsTest.SPECIFICATION);
            Ending ending = run.awaitEnd();
            assertEquals(RunStatus.FAILED, ending.status(), ending.causes()::toString);

            ObjectNode health = rendered(engineCase.health(run));
            assertEquals("FAILED", health.get("status").asText());
            assertNotNull(health.get("ended"), "the run's end");
            String failureCause = health.get("failure-cause").asText();
            assertTrue(failureCause.startsWith(ending.failure().toString()), failureCause);
            for (Throwable cause = ending.failure().getCause(); cause != null; cause = cause.getCause()) {
                assertTrue(failureCause.contains("Caused by: " + cause), () -> "each cause, in the stack trace: " + failureCause);
            }
            assertTrue(health.get(THREAD_DUMP).isObject(), "the threads when the run failed");
            assertEquals(3, health.at("/request-info/retry-on-failure-count").asInt(), "the refused document's attempts");
            assertEquals(3, engineCase.source().lines().stream().filter(EngineEdgePinsTest.DOC_1002::equals).count());
            // every request the source got is one attempt; the refused document's three are one request step. The
            // first page and that step are counted, and every other request at most once
            List<String> lines = engineCase.source().lines();
            int requests = health.at(REQUEST_COUNT).asInt();
            assertTrue(requests >= 2 && requests <= lines.size() - 2, () -> requests + " of " + lines);
            // the rebuilt resource takes its thread dump when it is told the end, later: the rest is the same
            ObjectNode live = timeless(engineCase.health(run));
            ObjectNode rebuilt = timeless(rebuilt(engineCase, run, recorder));
            assertTrue(rebuilt.remove(THREAD_DUMP).isObject(), "the rebuilt resource has a thread dump too");
            live.remove(THREAD_DUMP);
            assertEquals(live, rebuilt);
        }
    }

    // the page of the events from a position: ten at most, up to the last; the next position while entries remain
    static Answer events(Received request) {
        int from = Integer.parseInt(request.query("position"));
        int last = Integer.parseInt(request.query("stopAt"));
        int to = Math.min(from + 9, last);
        String items = IntStream.rangeClosed(from, to).mapToObj("{\"id\": \"%d\"}"::formatted).collect(Collectors.joining(", "));
        String next = to < last ? ", \"next\": \"%d\"".formatted(to + 1) : "";
        return Answer.json("{\"items\": [%s]%s}".formatted(items, next));
    }

    // L9: two workers at once, of 20 and 50 entries; each one's health is that of its own run, and is what its own
    // events tell
    @Test
    @Timeout(60)
    void thatTwoWorkersThatRunAtOnceEachHaveTheHealthOfTheirOwnEvents() throws Exception {
        WorkerEventsRecorder recorder = new WorkerEventsRecorder();
        try (EngineCase engineCase = recorded(recorder)) {
            engineCase.source().script(WorkerHealthEventsTest::events);
            Run first = engineCase.start(EVENTS.formatted(FIRST_WORKER, 20));
            Run second = engineCase.start(EVENTS.formatted(SECOND_WORKER, 50));
            assertEquals(RunStatus.COMPLETED, first.awaitEnd().status());
            assertEquals(RunStatus.COMPLETED, second.awaitEnd().status());

            JsonNode firstHealth = timeless(engineCase.health(first));
            JsonNode secondHealth = timeless(engineCase.health(second));
            assertEquals(List.of(FIRST_WORKER, FIRST_WORKER, FIRST_WORKER), List.of(firstHealth.get("name").asText(),
                    firstHealth.get("specificationId").asText(), firstHealth.at("/content-stream/topic").asText()));
            assertEquals(List.of(SECOND_WORKER, SECOND_WORKER, SECOND_WORKER), List.of(secondHealth.get("name").asText(),
                    secondHealth.get("specificationId").asText(), secondHealth.at("/content-stream/topic").asText()));
            assertEquals(List.of(20, 20, 2), List.of(firstHealth.at(EXPECTED).asInt(), firstHealth.at(COMPLETED).asInt(),
                    firstHealth.at(REQUEST_COUNT).asInt()), firstHealth.toString());
            assertEquals(List.of(50, 50, 5), List.of(secondHealth.at(EXPECTED).asInt(), secondHealth.at(COMPLETED).asInt(),
                    secondHealth.at(REQUEST_COUNT).asInt()), secondHealth.toString());
            assertEquals(List.of("1", "20"), List.of(firstHealth.at("/content-stream/start-position").asText(),
                    firstHealth.at("/content-stream/last-position").asText()));
            assertEquals(List.of("1", "50"), List.of(secondHealth.at("/content-stream/start-position").asText(),
                    secondHealth.at("/content-stream/last-position").asText()));

            // each one's health is what its own events tell
            assertEquals(firstHealth, timeless(rebuilt(engineCase, first, recorder)));
            assertEquals(secondHealth, timeless(rebuilt(engineCase, second, recorder)));
        }
    }
}
