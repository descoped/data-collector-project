package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a run leaves behind when it ends (inventory group K), as a caller can see it: the
 * threads it started (by name, compared with those that lived before it), the content it buffered in the store and
 * did not publish, and the files it wrote to the temporary directory. The test server's own threads (XNIO) start
 * when it needs them, so they are not the run's and are left out. Open connections to the source cannot be seen:
 * the scripted source sees requests, not connections. The engine deletes the file of an item stream when the steps of
 * its function have ended, however they end (X4).
 */
@ExtendWith(TestServerExtension.class)
class LeftBehindPinsTest {

    static final String TOPIC = "leftbehind";
    static final String ID = "jq '.id'";
    static final String ITEMS_PATH = "/items";
    static final String EMPTY = "{}";
    static final String DOC_2 = "/doc/2";

    // a GET of a page of three items; each asks for its document, then is stored
    static final String SPECIFICATION = """
            specification leftbehind "left behind" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "leftbehind"

              get list "https://source.test/items" {
                items %s key %s {
                  call doc(id = %s)
                  store item
                }
              }

              get doc(id) "https://source.test/doc/${id}" {
              }
            }
            """;
    static final String JQ = SPECIFICATION.formatted("jq '.items[]'", ID, ID);

    static final String PAGE = """
            {"items": [{"id": "1"}, {"id": "2"}, {"id": "3"}]}""";

    @Inject
    TestServer testServer;

    enum Ends {
        COMPLETED, FAILED, STOPPED
    }

    // threads that are not a run's: the test server's, and those the JVM starts by itself at any time, among them the
    // carriers of virtual threads (ForkJoinPool-N-worker-N), which it starts when a virtual thread needs one and keeps
    static final List<String> NOT_A_RUNS = List.of("XNIO", "Attach Listener", "ForkJoinPool.commonPool", "ForkJoinPool-",
            "Common-Cleaner");

    // the threads alive now that were not alive before, but those that are not a run's; each name with its numbers
    // as N
    static Set<String> started(Set<Thread> before) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> !before.contains(thread) && thread.isAlive())
                .map(Thread::getName)
                .filter(name -> NOT_A_RUNS.stream().noneMatch(name::startsWith))
                .map(name -> name.replaceAll("[0-9]+", "N"))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    // the document of item 2 is held, and refused when the run is to fail
    static Answer page(ScriptedSource.Received request, Ends end) {
        if (ITEMS_PATH.equals(request.path())) {
            return Answer.json(PAGE);
        }
        return end == Ends.FAILED && DOC_2.equals(request.path()) ? Answer.json(404, "{}") : Answer.json(EMPTY);
    }

    // K2, J4, A20: while item 2's document is held, the run has started the HTTP client's thread and its own, and item 3
    // is buffered in the store; its items run on virtual threads, which a list of the JVM's threads does not show, and
    // it starts no platform thread of its own. However the run ends, completed, failed (item 2 refused) or stopped,
    // every thread it started has ended a short while after it, and nothing it buffered stays in the store
    @ParameterizedTest
    @EnumSource(Ends.class)
    @Timeout(60)
    void thatARunLeavesNoThreadAndNothingBufferedHoweverItEnds(Ends end) throws Exception {
        Set<Thread> before = Thread.getAllStackTraces().keySet();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            // four threads: items 1 and 3 run beside item 2, whose document is held
            engineCase.settings().configure("data.collector.worker.threads", "4");
            engineCase.source().script(request -> page(request, end));
            ScriptedSource.Hold hold = engineCase.source().hold("GET", DOC_2);
            Run run = engineCase.start(JQ);
            try {
                assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "item 2 asks for its document");
                EngineCase.await(() -> "1".equals(engineCase.store().lastPosition(TOPIC))
                        && !engineCase.store().contentKeys(TOPIC, "3").isEmpty(), "item 1 is published and item 3 is buffered");
                assertEquals(Set.of("HttpClient-N-Worker-N", "specification-case-run"), started(before));
                if (end == Ends.STOPPED) {
                    run.stop();
                }
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(switch (end) {
                case COMPLETED -> WorkerStatus.COMPLETED;
                case FAILED -> WorkerStatus.FAILED;
                case STOPPED -> WorkerStatus.CANCELED;
            }, ending.status(), ending.causes()::toString);
            EngineCase.await(() -> started(before).isEmpty(), "every thread the run started has ended");
            assertEquals(Set.of(), engineCase.store().contentKeys(TOPIC, "3"), "nothing stays buffered");
            assertEquals(end == Ends.COMPLETED ? List.of("1", "2", "3") : List.of("1"), engineCase.positions(TOPIC));
        }
    }

    // K6, X25: a worker that is built and not run has made its HTTP client, and starts no thread: none lives after
    // the build that did not live before it
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatAWorkerBuiltAndNotRunStartsNoThread() {
        Set<Thread> before = Thread.getAllStackTraces().keySet();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.build(JQ);

            assertEquals(Set.of(), started(before));
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // K1, X4: a body streamed for xml-items leaves no file in the temporary directory after a run that completed. Should
    // one be left, the test deletes it
    @Test
    @Timeout(60)
    void thatAStreamedXmlBodyLeavesNoFileInTheTemporaryDirectory() throws Exception {
        Set<Path> before = LeftBehindFiles.snapshot();
        byte[] body = """
                <feed><entry><id>1</id><m>left behind by xml-items</m></entry></feed>""".getBytes(StandardCharsets.UTF_8);
        List<Path> left = List.of();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> ITEMS_PATH.equals(request.path())
                    ? new Answer(200, "application/xml", body, Duration.ZERO) : Answer.json(EMPTY));
            Ending ending = engineCase.run(SPECIFICATION.formatted("xml-items", "xpath '/entry/id'", "xpath '/entry/id'"));
            left = LeftBehindFiles.holding(before, body);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(), left);
        } finally {
            LeftBehindFiles.delete(left);
        }
    }

    // K1, X4: a body streamed for json-items leaves no file in the temporary directory after a run that was stopped
    // either. Should one be left, the test deletes it
    @Test
    @Timeout(60)
    void thatAStreamedJsonBodyLeavesNoFileInTheTemporaryDirectoryAfterAStop() throws Exception {
        Set<Path> before = LeftBehindFiles.snapshot();
        byte[] body = """
                [{"id": "1", "m": "left behind by a stopped run"}, {"id": "2"}, {"id": "3"}]""".getBytes(StandardCharsets.UTF_8);
        List<Path> left = List.of();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> ITEMS_PATH.equals(request.path())
                    ? new Answer(200, "application/json", body, Duration.ZERO) : Answer.json(EMPTY));
            ScriptedSource.Hold hold = engineCase.source().hold("GET", DOC_2);
            Run run = engineCase.start(SPECIFICATION.formatted("json-items", ID, ID));
            try {
                assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "item 2 asks for its document");
                run.stop();
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();
            left = LeftBehindFiles.holding(before, body);

            assertEquals(WorkerStatus.CANCELED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(), left);
        } finally {
            LeftBehindFiles.delete(left);
        }
    }
}
