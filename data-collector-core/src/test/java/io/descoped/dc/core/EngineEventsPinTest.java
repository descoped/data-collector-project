package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Observer;
import io.descoped.dc.core.EngineCase.Run;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the events one run gives the engine observers and the worker observers (L2, L4, L11, L12, L13, L16 of the
 * engine inventory), as an observer that a deployment adds hears them: what a new engine must send too. Each test is the text
 * of a specification (EngineCase) against a source it scripts: two pages of two entries and an empty last page; the
 * failing run's second page is refused on each of its three attempts. The events are written as lines, each the
 * event and the fields that tell it apart (a function's kind and name, a request's location, a topic, a position, a
 * count, a status), never a time, a duration or an id that differs between runs, and in three parts:
 *
 * - the run, in order: the worker's start and finish, the worker observers' start and finish, and the run's start (with
 *   its start function, topic and settings) and end (with its status and failure). They come on the thread that runs
 *   the worker, so their order is fixed; in a run that completes, every other event comes between the run's start
 *   and end.
 * - the positions released, in the order they are released: the order of the stream.
 * - every other event, counted: the pool's threads send them, so their order is not pinned here. The end of each
 *   request (its status), which the HTTP client's threads report, is counted too.
 *
 * What goes with today's engine is left out: nodeStarted (one for each node a handler runs) and the order the events
 * of the pool interleave with the node events, and the type of the node an entry fans out from (Parallel). They are
 * pinned in OldEngineEventsPinsTest. The kind of a function (Paginate, Get) is kept: the model has it too.
 *
 * The events are in golden files: run with -Dgolden.update=true to rewrite them after a deliberate change, and read
 * their diff.
 */
@ExtendWith(TestServerExtension.class)
class EngineEventsPinTest {

    static final Path GOLDEN = Path.of("src/test/resources/golden/events");
    static final String TOPIC = "events";
    // the events of the run itself, which the thread that runs the worker sends
    static final Set<String> FRAME = Set.of("workerStarted", "workerFinished", "runStarted", "runEnded",
            "worker observer start", "worker observer finish");
    static final String RELEASED = "positionsReleased";
    static final String RESPONDED = "responded";
    static final String INDENT = "  ";

    static final String SPECIFICATION = """
            specification EVENTS "events" {
              topic "events"
              header accept = "application/json"
              header Authorization = "Bearer synthetic-token"
              var nextPage = "0"

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                read-ahead 1
                keep-pages
                call page()
              }

              get page "https://source.test%s?page=${fromPage}" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next nextPage = jq '.page.number' as currentPage | ${cast.toLong(currentPage) + 1}
              }
            }
            """;
    static final List<String> PAGES = List.of("""
            {"page": {"number": 0}, "items": [{"id": "1001"}, {"id": "1002"}]}""", """
            {"page": {"number": 1}, "items": [{"id": "1003"}, {"id": "1004"}]}""", """
            {"page": {"number": 2}, "items": []}""");

    @Inject
    TestServer testServer;

    // the pages under /items, and the same under /refused/items but that page 1 is refused (404)
    static Answer pages(Received request) {
        String page = request.query("page");
        if ("/refused/items".equals(request.path()) && "1".equals(page)) {
            return Answer.json(404, EngineEdgePinsTest.NOT_FOUND);
        }
        return Answer.json(PAGES.get(Integer.parseInt(page)));
    }

    /**
     * An engine observer that writes down every event it hears as a line, in the order it hears them, of every thread.
     */
    static final class Recorder implements EngineObserver {

        private final List<String> lines = new ArrayList<>();

        void note(String line) {
            synchronized (lines) {
                lines.add(line);
            }
        }

        List<String> lines() {
            synchronized (lines) {
                return List.copyOf(lines);
            }
        }

        // a function as its kind and name
        static String function(NodeEvent node) {
            return node.type() + " " + node.id();
        }

        @Override
        public void workerStarted(WorkerEvent worker) {
            note("workerStarted " + worker.specificationId() + " " + worker.name());
        }

        @Override
        public void workerFinished(WorkerEvent worker, String status) {
            note("workerFinished " + worker.specificationId() + " " + status);
        }

        @Override
        public RequestObservation requestStarted(RequestEvent request) {
            note("requestStarted " + request.location());
            return new RequestObservation() {
                @Override
                public void responded(int statusCode, boolean emptyResponse) {
                    note(RESPONDED + " " + statusCode + (emptyResponse ? " empty" : ""));
                }

                @Override
                public void failed(Throwable failure) {
                    note("request failed " + failure.getClass().getSimpleName());
                }
            };
        }

        @Override
        public void requestRetried(RequestEvent request, int attempt) {
            note("requestRetried " + request.location() + " " + attempt);
        }

        @Override
        public void runStarted(RunEvent run) {
            RunEvent.Settings settings = run.settings();
            note("runStarted " + function(run.start()) + " " + run.topic() + "; client timeout "
                    + settings.clientTimeoutSeconds() + " s, request timeout " + settings.requestTimeoutSeconds()
                    + " s, headers " + new TreeMap<>(settings.headers()) + ", certificate bundle " + settings.sslBundleName()
                    + ", pool " + settings.corePoolSize() + " to " + settings.maximumPoolSize());
        }

        @Override
        public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
            note("runEnded " + worker.specificationId() + " " + status + (failure == null ? "" : ": " + failure.getClass().getSimpleName()));
        }

        @Override
        public void attemptFailed(NodeEvent operation, int attempt) {
            note("attemptFailed " + function(operation) + " " + attempt);
        }

        @Override
        public void requestCompleted(NodeEvent operation, Duration duration) {
            note("requestCompleted " + function(operation));
        }

        @Override
        public void operationFailed(RequestEvent request, Throwable failure) {
            note("operationFailed " + request.location() + ": " + failure.getClass().getSimpleName());
        }

        @Override
        public void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
            note("paginateStarted " + function(paginate) + " " + prefetchThreshold);
        }

        @Override
        public void pageStarted(NodeEvent paginate) {
            note("pageStarted " + function(paginate));
        }

        @Override
        public void pageCompleted(NodeEvent paginate) {
            note("pageCompleted " + function(paginate));
        }

        @Override
        public void pageEntriesCompleted(NodeEvent paginate) {
            note("pageEntriesCompleted " + function(paginate));
        }

        @Override
        public void positionsExpected(NodeEvent paginate, int count) {
            note("positionsExpected " + function(paginate) + " " + count);
        }

        @Override
        public void positionsCompleted(NodeEvent paginate, int count) {
            note("positionsCompleted " + function(paginate) + " " + count);
        }

        // the type of the node an entry fans out from is today's engine's: left out
        @Override
        public void entryFannedOut(NodeEvent parallel) {
            note("entryFannedOut");
        }

        @Override
        public Observation addingPage(ContentEvent content) {
            note("addingPage " + content.topic());
            return Observation.NONE;
        }

        @Override
        public void entryBuffered(ContentEvent content) {
            note("entryBuffered " + content.topic());
        }

        @Override
        public void documentBuffered(ContentEvent content) {
            note("documentBuffered " + content.topic());
        }

        @Override
        public Observation publishing(ContentEvent content, int positions) {
            note("publishing " + content.topic() + " " + positions);
            return Observation.NONE;
        }

        @Override
        public void positionsReleased(PositionEvent first, PositionEvent last) {
            note(RELEASED + " " + first.topic() + " " + first.position() + " " + last.position());
        }

        @Override
        public void positionRead(PositionEvent position) {
            note("positionRead " + position.topic() + " " + position.position());
        }
    }

    static String name(String line) {
        return FRAME.stream().filter(line::startsWith).findFirst().orElse(line.split(" ", 2)[0]);
    }

    // the lines the recorder wrote down in one run, after every request has ended
    List<String> recorded(String path, Status expected, List<Ending> ending) throws InterruptedException {
        Recorder recorder = new Recorder();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(EngineEventsPinTest::pages);
            // one thread, as the pin of today's engine has it (OldEngineEventsPinsTest); what is pinned here does not
            // depend on it: the pool's events are counted, not ordered
            engineCase.settings().configure("data.collector.worker.threads", "1");
            engineCase.settings().observer(new Observer(() -> recorder.note("worker observer start"),
                    status -> recorder.note("worker observer finish " + status)));
            engineCase.listen(recorder);
            Ending end = engineCase.run(SPECIFICATION.formatted(path));
            assertEquals(expected, end.status(), end.causes()::toString);
            awaitResponses(recorder);
            ending.add(end);
        }
        return recorder.lines();
    }

    static String text(List<String> lines, Ending ending) {
        StringBuilder text = new StringBuilder("the run, in order:\n");
        lines.stream().filter(line -> FRAME.contains(name(line))).forEach(line -> text.append(INDENT).append(line).append('\n'));
        text.append("the positions released, in order:\n");
        lines.stream().filter(line -> line.startsWith(RELEASED)).forEach(line -> text.append(INDENT).append(line).append('\n'));
        text.append("every other event, counted:\n");
        Map<String, Integer> counted = new TreeMap<>();
        lines.stream().filter(line -> !FRAME.contains(name(line)) && !line.startsWith(RELEASED))
                .forEach(line -> counted.merge(line, 1, Integer::sum));
        counted.forEach((line, count) -> text.append(INDENT).append(count).append(" x ").append(line).append('\n'));
        text.append("the run's failure, and its causes, as their classes:\n");
        for (Throwable cause = ending.failure(); cause != null; cause = cause.getCause()) {
            text.append(INDENT).append(cause.getClass().getSimpleName()).append('\n');
        }
        return text.toString();
    }

    // the HTTP client reports the end of a request on a thread of its own, which may come after the run returns
    static void awaitResponses(Recorder recorder) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (count(recorder, "requestStarted") > count(recorder, RESPONDED) && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        assertEquals(count(recorder, "requestStarted"), count(recorder, RESPONDED), "every request has ended");
    }

    static long count(Recorder recorder, String name) {
        return recorder.lines().stream().filter(line -> line.startsWith(name + " ")).count();
    }

    // in a run that completes, every event of the pool comes after the run's start and before its end
    static void assertBetweenStartAndEnd(String events, List<String> lines) {
        int start = indexOf(lines, "runStarted");
        int end = indexOf(lines, "runEnded");
        for (int i = 0; i < lines.size(); i++) {
            if (!FRAME.contains(name(lines.get(i)))) {
                assertTrue(i > start && i < end, () -> "between the run's start and end: " + events);
            }
        }
    }

    static int indexOf(List<String> lines, String name) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(name + " ")) {
                return i;
            }
        }
        return -1;
    }

    @Test
    @Timeout(60)
    void thatARunOfTwoPagesGivesTheseEvents() throws Exception {
        List<Ending> ending = new ArrayList<>();
        List<String> lines = recorded("/items", Status.COMPLETED, ending);
        String events = text(lines, ending.getFirst());
        assertBetweenStartAndEnd(events, lines);
        StreamSnapshot.assertGolden(events, GOLDEN.resolve("completed.txt"));
    }

    @Test
    @Timeout(60)
    void thatARunWhoseSecondPageIsRefusedGivesTheseEvents() throws Exception {
        List<Ending> ending = new ArrayList<>();
        String events = text(recorded("/refused/items", Status.FAILED, ending), ending.getFirst());
        assertTrue(events.contains("workerFinished EVENTS FAILED"), "the run fails");
        StreamSnapshot.assertGolden(events, GOLDEN.resolve("failed.txt"));
    }

    // L16: the run's status is decided before its topics close. When closing the topics then throws, the run throws,
    // but runEnded, the worker observers and the health heard COMPLETED, and every position is on the topic. When the
    // topic and its page topic both fail to close, the topic's failure is lost: the close of the page topic runs in a
    // finally block, and its exception replaces the first (Worker.run). A defect, I believe: the failure the comment
    // there says is reported is not
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatARunWhoseTopicFailsToCloseIsHeardAsCompletedAndThrows() throws Exception {
        Recorder recorder = new Recorder();
        List<Status> finished = new CopyOnWriteArrayList<>();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(EngineEventsPinTest::pages);
            engineCase.settings().closeTopicsAtEnd().health()
                    .observer(new Observer(() -> {
                    }, finished::add));
            engineCase.listen(recorder);
            ContentStore failingClose = RunEndPinsTest.proxy(ContentStore.class, (proxy, method, args) -> {
                if ("closeTopic".equals(method.getName())) {
                    throw new IllegalStateException("the store fails to close " + args[0]);
                }
                return RunEndPinsTest.invoke(method, engineCase.store(), args);
            });
            Run run = engineCase.start(SPECIFICATION.formatted("/items"), failingClose);
            Ending ending = run.awaitEnd();

            assertEquals(Status.COMPLETED, ending.status(), "the case's observer heard");
            assertEquals(List.of(Status.COMPLETED), finished, "the caller's observer heard");
            // both closes throw: the page topic's failure is thrown and the topic's is lost, not even suppressed
            assertEquals(List.of("IllegalStateException: the store fails to close events-pages"), ending.causes());
            assertEquals(0, ending.failure().getSuppressed().length);
            assertEquals("COMPLETED", WorkerHealthPinTest.rendered(engineCase.health(run)).get("status").asText());
            assertEquals(List.of("runEnded EVENTS COMPLETED", "workerFinished EVENTS COMPLETED"), recorder.lines().stream()
                    .filter(line -> line.startsWith("runEnded") || line.startsWith("workerFinished")).toList());
            assertEquals(List.of("1001", "1002", "1003", "1004"), engineCase.positions(TOPIC));
        }
    }
}
