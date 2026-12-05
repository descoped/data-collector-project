package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The old engine only: pins of the events and metrics that name a node of today's engine, which a new engine, having
 * no nodes and no handlers, cannot send the same. They go when today's engine goes. Each run is built with today's
 * node builders, so it runs on today's engine whatever engine the text tests run on. What a caller sees of the same
 * runs, and keeps, is pinned from text: the health in WorkerHealthPinTest, the events in EngineEventsPinTest, the
 * metrics in EngineObserverMetricsTest.
 *
 * - The whole sequence of events of a run (L10, L11): nodeStarted for every node a handler runs (queries, conditions
 *   and validators too) with the node's type and id, the failures of nodes, and how the events of the pool interleave
 *   with them on one thread. The run is two pages of two entries and an empty last page; the failing run's second page
 *   is refused on each of its three attempts. The worker has one thread, so the events of its pool come in one order;
 *   the events heard on the thread that runs the worker are listed apart from those of the pool, and the ends of the
 *   requests, which the HTTP client's threads report, are counted apart. The events are in golden files,
 *   golden/old-engine-events (moved from data-collector-samples, unchanged): run with -Dgolden.update=true to rewrite
 *   them after a deliberate change, and read their diff.
 * - The "type" label values of dc_node_duration in one run (L10), and dc_node_failure of a failed GET (L14).
 */
@ExtendWith(TestServerExtension.class)
class OldEngineEventsPinsTest {

    static final String ORIGIN = "https://api.example.test";
    static final String TOPIC = "events";
    static final String ITEMS = ".items[]";
    static final String NEXT_PAGE = "nextPage";
    static final String FROM_PAGE = "fromPage";
    static final String POSITION = "${position}";
    static final String TYPE = "type";
    static final String PAGE = "page";
    static final String INDENT = "  ";
    static final String FAILED_WITH = ": ";
    static final String GET_TYPE = "Get";
    static final Path GOLDEN = Path.of("src/test/resources/golden/old-engine-events");
    static final Pattern NODE_DURATION_COUNT = Pattern.compile("dc_node_duration_count\\{type=\"([^\"]+)\"} (\\S+)");
    static final List<String> PAGES = List.of(
            "{\"page\": {\"number\": 0}, \"items\": [{\"id\": \"1001\"}, {\"id\": \"1002\"}]}",
            "{\"page\": {\"number\": 1}, \"items\": [{\"id\": \"1003\"}, {\"id\": \"1004\"}]}",
            "{\"page\": {\"number\": 2}, \"items\": []}");

    @Inject
    TestServer testServer;

    // pages under the path: each entry is stored and published, each complete page committed, and the next page read
    // once every entry of a page is published
    static SpecificationBuilder pages(String path) {
        return Specification.start("EVENTS", "events", "loop")
                .configure(context().topic(TOPIC).variable(NEXT_PAGE, "0"))
                .function(paginate("loop")
                        .variable(FROM_PAGE, "${nextPage}")
                        .addPageContent(FROM_PAGE)
                        .iterate(execute(PAGE))
                        .prefetchThreshold(1)
                        .until(whenVariableIsNull(NEXT_PAGE)))
                .function(get(PAGE)
                        .url(ORIGIN + path + "?page=${fromPage}")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(".id")))
                        .pipe(nextPage().output(NEXT_PAGE, eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent(POSITION, "item"))
                                .pipe(publish(POSITION)))
                        .returnVariables(NEXT_PAGE));
    }

    // the pages under /items, and the same under /refused/items but that page 1 is refused (404)
    static Answer pages(Received request) {
        String page = request.query(PAGE);
        if ("/refused/items".equals(request.path()) && "1".equals(page)) {
            return Answer.json(404, "{\"error\": \"not found\"}");
        }
        return Answer.json(PAGES.get(Integer.parseInt(page)));
    }

    // the origin sent to the scripted source; one worker thread; no wait between attempts
    Map<String, String> configuration() {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "discarding");
        configuration.put("data.collector.worker.threads", "1");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", Simulator.hostMapping(testServer, ORIGIN, ScriptedSource.NAME));
        return configuration;
    }

    /**
     * An engine observer that writes down the events it hears as lines: the event, and the fields that tell it apart
     * (a node's type and id, a request's location, a topic, a position, a count), never a time, a duration or an id
     * that differs between runs. Each line goes to the list of the thread that heard it: the thread that runs the
     * worker, or another (the worker's pool). The end of a request, which the HTTP client's own threads report, goes
     * to a list of its own.
     */
    static final class Recorder implements EngineObserver {

        private final Thread runThread = Thread.currentThread();
        private final List<String> run = new ArrayList<>();
        private final List<String> other = new ArrayList<>();
        private final List<String> responses = new ArrayList<>();

        synchronized List<String> run() {
            return List.copyOf(run);
        }

        synchronized List<String> other() {
            return List.copyOf(other);
        }

        synchronized List<String> responses() {
            return List.copyOf(responses);
        }

        synchronized void note(String line) {
            Thread thread = Thread.currentThread();
            if (thread == runThread) {
                run.add(line);
            } else {
                // a line from a thread of the HTTP client is marked, so that an engine that moves work there shows as
                // that, not as a new order
                other.add(thread.getName().startsWith("HttpClient-") ? "[client] " + line : line);
            }
        }

        synchronized void responded(String line) {
            responses.add(line);
        }

        static String node(NodeEvent node) {
            return node.type() + (node.id() == null ? "" : " " + node.id());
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
        public Observation nodeStarted(NodeEvent node) {
            note("node " + node(node));
            return new Observation() {
                @Override
                public void failed(Throwable failure) {
                    note("node failed " + node(node) + FAILED_WITH + failure.getClass().getSimpleName());
                }
            };
        }

        @Override
        public RequestObservation requestStarted(RequestEvent request) {
            note("request " + request.location());
            return new RequestObservation() {
                @Override
                public void responded(int statusCode, boolean emptyResponse) {
                    Recorder.this.responded("responded " + statusCode + (emptyResponse ? " empty" : ""));
                }
            };
        }

        @Override
        public void requestRetried(RequestEvent request, int attempt) {
            note("requestRetried " + request.location() + " " + attempt);
        }

        @Override
        public void runStarted(RunEvent run) {
            note("runStarted " + node(run.start()) + " " + run.topic());
        }

        @Override
        public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
            note("runEnded " + status + (failure == null ? "" : FAILED_WITH + failure.getClass().getSimpleName()));
        }

        @Override
        public void attemptFailed(NodeEvent operation, int attempt) {
            note("attemptFailed " + node(operation) + " " + attempt);
        }

        @Override
        public void requestCompleted(NodeEvent operation, Duration duration) {
            note("requestCompleted " + node(operation));
        }

        @Override
        public void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
            note("paginateStarted " + node(paginate) + " " + prefetchThreshold);
        }

        @Override
        public void pageStarted(NodeEvent paginate) {
            note("pageStarted " + node(paginate));
        }

        @Override
        public void pageEntriesCompleted(NodeEvent paginate) {
            note("pageEntriesCompleted " + node(paginate));
        }

        @Override
        public void positionsExpected(NodeEvent paginate, int count) {
            note("positionsExpected " + node(paginate) + " " + count);
        }

        @Override
        public void positionsCompleted(NodeEvent paginate, int count) {
            note("positionsCompleted " + node(paginate) + " " + count);
        }

        @Override
        public void positionsReleased(PositionEvent first, PositionEvent last) {
            note("positionsReleased " + first.topic() + " " + first.position() + " " + last.position());
        }

        @Override
        public void positionRead(PositionEvent position) {
            note("positionRead " + position.topic() + " " + position.position());
        }

        @Override
        public void operationFailed(RequestEvent request, Throwable failure) {
            note("operationFailed " + request.location() + FAILED_WITH + failure.getClass().getSimpleName());
        }

        @Override
        public void pageCompleted(NodeEvent paginate) {
            note("pageCompleted " + node(paginate));
        }

        @Override
        public void entryFannedOut(NodeEvent parallel) {
            note("entryFannedOut " + node(parallel));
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
    }

    // the events of one run on the calling thread, and its failure as class names, as the text of its golden file
    String events(String path) {
        Simulator.scripted().reset();
        Simulator.scripted().script(OldEngineEventsPinsTest::pages);
        Map<String, String> configuration = configuration();
        Recorder recorder = new Recorder();
        EngineObservers.instance().add(recorder);
        RuntimeException failure = null;
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(pages(path))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .workerObserver(new WorkerObserver(
                            observable -> recorder.note("worker observer start"),
                            (observable, status) -> recorder.note("worker observer finish " + status)))
                    .build();
            try {
                worker.run();
            } catch (RuntimeException e) {
                failure = e;
            }
            awaitResponses(recorder);
        } finally {
            EngineObservers.instance().remove(recorder);
            Simulator.scripted().reset();
        }
        StringBuilder text = new StringBuilder();
        text.append("on the thread that runs the worker:\n");
        recorder.run().forEach(line -> text.append(INDENT).append(line).append('\n'));
        text.append("on the other threads (the worker's pool; a line of the HTTP client's threads starts with [client]):\n");
        recorder.other().forEach(line -> text.append(INDENT).append(line).append('\n'));
        text.append("requests ended, counted:\n");
        recorder.responses().stream().sorted().forEach(line -> text.append(INDENT).append(line).append('\n'));
        text.append("the run's failure, and its causes:\n");
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append(INDENT).append(cause.getClass().getName()).append('\n');
        }
        return text.toString();
    }

    // the HTTP client reports the end of a request on a thread of its own, which may come after the run returns
    static void awaitResponses(Recorder recorder) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (requestsStarted(recorder) > recorder.responses().size() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        assertEquals(requestsStarted(recorder), recorder.responses().size(), "every request has ended");
    }

    static long requestsStarted(Recorder recorder) {
        return Stream.concat(recorder.run().stream(), recorder.other().stream())
                .filter(line -> line.startsWith("request ") || line.startsWith("[client] request "))
                .count();
    }

    @Test
    @Timeout(60)
    void thatARunOfTwoPagesGivesTheseEvents() {
        String events = events("/items");
        assertTrue(events.endsWith("causes:\n"), "the run does not fail");
        StreamSnapshot.assertGolden(events, GOLDEN.resolve("completed.txt"));
    }

    @Test
    @Timeout(60)
    void thatARunWhoseSecondPageIsRefusedGivesTheseEvents() {
        String events = events("/refused/items");
        assertTrue(events.contains("workerFinished EVENTS FAILED"), "the run fails");
        StreamSnapshot.assertGolden(events, GOLDEN.resolve("failed.txt"));
    }

    static Map<String, Double> nodeDurationCounts() {
        Map<String, Double> counts = new TreeMap<>();
        MetricSamples.text().lines().forEach(line -> {
            Matcher matcher = NODE_DURATION_COUNT.matcher(line);
            if (matcher.matches()) {
                counts.put(matcher.group(1), Double.parseDouble(matcher.group(2)));
            }
        });
        return counts;
    }

    // RecordedSourceTest's specification of the recording, built with today's node builders
    static SpecificationBuilder recordedSpecification() {
        return Specification.start("SAMPLE-ITEMS", "items", "loop")
                .configure(context()
                        .topic("sample-items")
                        .header("accept", "application/json")
                        .variable("nextPage", "${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}"))
                .function(paginate("loop")
                        .variable("fromPage", "${nextPage}")
                        .addPageContent("fromPage")
                        .iterate(execute("page"))
                        .prefetchThreshold(5)
                        .until(whenVariableIsNull("nextPage")))
                .function(get("page")
                        .url("https://api.example.test/api/items?page=${fromPage}&size=2")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(nextPage().output("nextPage", eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("${position}", "item"))
                                .pipe(publish("${position}")))
                        .returnVariables("nextPage"));
    }

    // the node types of the run of WorkerHealthPinTest, the "type" label values of dc_node_duration whose count rose;
    // the request node ran three times
    @Test
    @Timeout(60)
    void thatTheRunOfTheHealthPinHasTheseNodeTypes() throws Exception {
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.example.test", RecordedSourceTest.RECORDING));
        // the metrics are the JVM's: this holds while test classes run one after another and no other worker runs
        Map<String, Double> before = nodeDurationCounts();
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(recordedSpecification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
        }

        Map<String, Double> after = nodeDurationCounts();
        List<String> types = after.keySet().stream()
                .filter(type -> after.get(type) > before.getOrDefault(type, 0d))
                .toList();
        assertEquals(List.of("AddContent", "Eval", "Execute", GET_TYPE, "HttpStatusValidation", "JqPath", "NextPage", "Paginate",
                "Parallel", "Publish", "Sequence", "WhenVariableIsNull"), types, "the type label of dc_node_duration in one run");
        assertEquals(3d, after.get(GET_TYPE) - before.getOrDefault(GET_TYPE, 0d), "the request node ran once a page");
    }

    // a GET whose three attempts fail: the node fails once, and is timed once
    @Test
    @Timeout(60)
    void thatAFailedGetIsCountedByItsNodeType() {
        Simulator.scripted().reset();
        Simulator.scripted().script(request -> Answer.json(404, "{\"error\": \"not found\"}"));
        double failures = MetricSamples.value("dc_node_failure_total", new String[]{TYPE}, new String[]{GET_TYPE});
        double durations = MetricSamples.value("dc_node_duration_count", new String[]{TYPE}, new String[]{GET_TYPE});
        Map<String, String> configuration = new LinkedHashMap<>(configuration());
        configuration.put("data.collector.http.request.retryCount", "3");
        try {
            Worker worker = Worker.newBuilder()
                    .specification(Specification.start("observer-failure", "failure", "page")
                            .function(get(PAGE)
                                    .url(ORIGIN + "/does-not-exist")
                                    .validate(status().success(200))))
                    .configuration(configuration)
                    .build();
            assertThrows(RuntimeException.class, worker::run);
        } finally {
            Simulator.scripted().reset();
        }

        assertEquals(failures + 1, MetricSamples.value("dc_node_failure_total", new String[]{TYPE}, new String[]{GET_TYPE}), MetricSamples::text);
        assertEquals(durations + 1, MetricSamples.value("dc_node_duration_count", new String[]{TYPE}, new String[]{GET_TYPE}), MetricSamples::text);
    }
}
