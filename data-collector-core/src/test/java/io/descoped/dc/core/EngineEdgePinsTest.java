package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.GetBuilder;
import io.descoped.dc.api.node.builder.ParallelBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what the stream judges do not look at, on the engine as it is, defects included: a later change of any of
 * them changes its pin on purpose. Each test drives whole runs against a made-up recording, recorded/edges, and looks
 * only at what comes out: the requests the source saw, the topic and its page topic, the status the worker observers
 * hear and the failure the caller gets. The source holds a request where a test needs an order (hold, awaitHeld,
 * release); a test waits for a state it can see, never for a time.
 *
 * - A failure in the middle of a page: one entry is refused while the entries around it run.
 * - A stop while the engine waits: a terminate, as the server stops a task, while the source holds the first page,
 *   the read-ahead page, or the request of an entry. A stop while the engine waits for a read-ahead nobody asks for
 *   (no prefetchThreshold) is pinned in DefectPinsTest (C3, C6).
 * - Shapes no example has: a Sequence after a Parallel, a paginate with two targets, a page with two sequences, a
 *   NextPage after the Parallel, the same position twice in one page. A Publish of a position that has no content is
 *   pinned in DefectPinsTest (C5).
 */
@ExtendWith(TestServerExtension.class)
class EngineEdgePinsTest {

    static final String RECORDING = "edges";
    static final String ORIGIN = "https://api.example.test";
    static final String ITEMS = ".items[]";
    static final String ID = ".id";
    static final String POSITION = "position";
    static final String POSITION_EXPRESSION = "${position}";
    static final String POSITION_LINE = "position ";
    static final String ITEM = "item";
    static final String LIST = "list";
    static final String LOOP = "loop";
    static final String PAGE = "page";
    static final String DOC = "doc";
    static final String FROM_PAGE = "fromPage";
    static final String NEXT_PAGE = "nextPage";
    static final String NEXT = "next";
    static final String PAGES_SUFFIX = "-pages";
    static final String PAGES = "pages";
    static final String GET = "GET ";
    static final String THE_RUN_ENDS = "the run ends";
    static final String SPECIFICATION = "EDGES";
    static final String FAILURE = "failure";
    static final String REFUSED_REQUEST = "GET /failure/doc/1002";
    static final String FIRST_PAGE_REQUEST = "GET /pages/items?page=0";
    static final String SHAPE_LIST = "/shape/list";
    static final String SHAPE_GATE = "/shape/gate";

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, ORIGIN, RECORDING));
        return configuration;
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // a run on its own thread, with the status its observer heard (null until the run ends) and the failure it threw
    // the runs this test started on a thread of their own
    private final List<Running> started = new ArrayList<>();

    record Running(Worker worker, Thread thread, AtomicReference<WorkerStatus> status, AtomicReference<Throwable> failure) {
    }

    Worker worker(SpecificationBuilder specification, ContentStore contentStore, AtomicReference<WorkerStatus> status) {
        return Worker.newBuilder()
                .specification(specification)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(outcome)))
                .build();
    }

    Running start(SpecificationBuilder specification, ContentStore contentStore) {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Worker worker = worker(specification, contentStore, status);
        Thread thread = new Thread(() -> {
            try {
                worker.run();
            } catch (RuntimeException e) {
                failure.set(e);
            }
        }, "edge-pin-run");
        thread.start();
        Running running = new Running(worker, thread, status, failure);
        started.add(running);
        return running;
    }

    // a run that a failed test left behind is stopped and has ended before the next test resets the source, so that
    // a failure stays in its own test
    @AfterEach
    void endTheRunsOfTheTest() throws InterruptedException {
        RecordedSource.release(RECORDING);
        for (Running running : started) {
            if (running.thread().isAlive()) {
                running.worker().terminate();
                running.thread().join(TimeUnit.SECONDS.toMillis(30));
            }
        }
    }

    // a run on the calling thread; the status it ends with
    WorkerStatus run(SpecificationBuilder specification, ContentStore contentStore) {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        worker(specification, contentStore, status).run();
        return status.get();
    }

    static void awaitEnd(Running running) throws InterruptedException {
        running.thread().join(TimeUnit.SECONDS.toMillis(30));
        assertFalse(running.thread().isAlive(), THE_RUN_ENDS);
    }

    // waits, at most 20 seconds, for a state the test can see
    static void await(BooleanSupplier condition, String what) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        assertTrue(condition.getAsBoolean(), what);
    }

    static List<String> lines(String snapshot, String prefix) {
        return snapshot.lines().filter(line -> line.startsWith(prefix)).toList();
    }

    static List<String> positions(ContentStore contentStore, String topic) throws InterruptedException {
        return lines(StreamSnapshot.read(contentStore, topic), POSITION_LINE).stream()
                .map(line -> line.substring(POSITION_LINE.length()))
                .toList();
    }

    // the requests from the n-th on, sorted: entries ask in any order
    static List<String> requestsFrom(int first) {
        List<String> requests = RecordedSource.requests(RECORDING);
        return requests.subList(first, requests.size()).stream().sorted().toList();
    }

    static boolean requested(String target) {
        return RecordedSource.requests(RECORDING).contains(GET + target);
    }

    // the failure and its causes, outermost first, as class names and messages
    static List<String> chain(Throwable failure) {
        List<String> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            chain.add(cause.getClass().getSimpleName() + ": " + cause.getMessage());
        }
        return chain;
    }

    static boolean isTerminated(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TerminationException) {
                return true;
            }
        }
        return false;
    }

    // pages of 3, 1 and 0 entries, under /<prefix>; each entry asks for its document, then stores its item and
    // publishes it. A run resumes at the page after the last complete page, and reads ahead only once every entry of
    // the page is published (prefetchThreshold 1). The NextPage step is before the Parallel, or after it.
    static SpecificationBuilder pages(String prefix, String topic, boolean nextPageAfterParallel) {
        ParallelBuilder entries = parallel(jqpath(ITEMS))
                .variable(POSITION, jqpath(ID))
                .pipe(execute(DOC).inputVariable("id", jqpath(ID)))
                .pipe(addContent(POSITION_EXPRESSION, ITEM))
                .pipe(publish(POSITION_EXPRESSION));
        GetBuilder page = get(PAGE)
                .url(ORIGIN + "/" + prefix + "/items?page=${fromPage}")
                .validate(status().success(200))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)));
        if (nextPageAfterParallel) {
            page.pipe(entries).pipe(nextPage().output(NEXT_PAGE, eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")));
        } else {
            page.pipe(nextPage().output(NEXT_PAGE, eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}"))).pipe(entries);
        }
        return Specification.start(SPECIFICATION, PAGES, LOOP)
                .configure(context()
                        .topic(topic)
                        .variable(NEXT_PAGE, "${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}"))
                .function(paginate(LOOP)
                        .variable(FROM_PAGE, "${nextPage}")
                        .addPageContent(FROM_PAGE)
                        .iterate(execute(PAGE))
                        .prefetchThreshold(1)
                        .until(whenVariableIsNull(NEXT_PAGE)))
                .function(page.returnVariables(NEXT_PAGE))
                .function(get(DOC)
                        .url(ORIGIN + "/" + prefix + "/doc/${id}")
                        .validate(status().success(200)));
    }

    // the requests of a run of the pages from page 0 to the end, sorted
    static List<String> wholeRun(String prefix) {
        return List.of(
                GET + "/" + prefix + "/doc/1001", GET + "/" + prefix + "/doc/1002", GET + "/" + prefix + "/doc/1003",
                GET + "/" + prefix + "/doc/1004",
                GET + "/" + prefix + "/items?page=0", GET + "/" + prefix + "/items?page=1", GET + "/" + prefix + "/items?page=2");
    }

    // ---- a failure in the middle of a page ----

    // the document of 1002 is refused on each of the three attempts (404). The source holds its first attempt until
    // 1001 is published and 1003 has asked for its document: 1001 stays in the stream, 1003 is fetched and not
    // published, the page is not committed and the run fails with the refusal, wrapped. The resume fetches the page
    // again from its first entry: 1001 is fetched again and not written again, 1002 (now answered) and 1003 follow.
    @Test
    @Timeout(120)
    void thatARefusedEntryInTheMiddleOfAPageFailsTheRunAndTheResumeFetchesTheWholePageAgain() throws Exception {
        String topic = "edge-failure";
        RecordedSource.reset(RECORDING);
        RecordedSource.hold(RECORDING, "GET", "/failure/doc/1002");
        try (ContentStore contentStore = store()) {
            Running running = start(pages(FAILURE, topic, false), contentStore);
            try {
                assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "1002 asks for its document");
                await(() -> "1001".equals(contentStore.lastPosition(topic)) && requested("/failure/doc/1003"),
                        "1001 is published and 1003 has asked for its document");
            } finally {
                RecordedSource.release(RECORDING);
            }
            awaitEnd(running);

            assertEquals(WorkerStatus.FAILED, running.status().get());
            Throwable failure = running.failure().get();
            assertNotNull(failure, "the caller gets the failure");
            List<String> chain = chain(failure);
            assertEquals(3, chain.size(), chain::toString);
            assertTrue(chain.get(0).startsWith("CompletionException: java.lang.IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(1).startsWith("IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(2).startsWith("HttpErrorException: ") && chain.get(2).contains("[404]"), () -> "with the last refusal as its cause: " + chain);
            List<String> failed = RecordedSource.requests(RECORDING);
            assertEquals(List.of(
                    "GET /failure/doc/1001", REFUSED_REQUEST, REFUSED_REQUEST, REFUSED_REQUEST,
                    "GET /failure/doc/1003", "GET /failure/items?page=0"), requestsFrom(0), "no read-ahead: the page never completed");
            assertEquals(List.of("1001"), positions(contentStore, topic));
            assertEquals(List.of(), positions(contentStore, topic + PAGES_SUFFIX), "the failed page is not committed");

            assertEquals(WorkerStatus.COMPLETED, run(pages(FAILURE, topic, false), contentStore));
            assertEquals(wholeRun(FAILURE), requestsFrom(failed.size()), "the resume starts at the failed page's first entry");
            assertEquals(List.of("1001", "1002", "1003", "1004"), positions(contentStore, topic), "each position once, in order");
            assertEquals(List.of("0", "1"), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // ---- a stop while the engine waits ----

    // the run is stopped, as the server stops a task, while the source holds a request; the request is not aborted:
    // the run has not ended when terminate() returns, and ends once the source answers. A held page is answered and
    // its entries fan out, but none of them runs a step. The run ends CANCELED, with a TerminationException as the
    // failure or as its cause (whether it is wrapped depends on which thread sees the stop first).
    Running stopWhileHeld(ContentStore contentStore, String topic, String heldTarget, BooleanSupplier readyToStop) throws InterruptedException {
        RecordedSource.reset(RECORDING);
        RecordedSource.hold(RECORDING, "GET", heldTarget);
        Running running = start(pages(PAGES, topic, false), contentStore);
        try {
            assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the source holds " + heldTarget);
            await(readyToStop, "the run is where the test stops it");
            running.worker().terminate();
            assertNull(running.status().get(), "the run does not end while the source holds its request");
        } finally {
            RecordedSource.release(RECORDING);
        }
        awaitEnd(running);
        assertEquals(WorkerStatus.CANCELED, running.status().get());
        assertTrue(isTerminated(running.failure().get()), () -> "the run is stopped: " + chain(running.failure().get()));
        return running;
    }

    @Test
    @Timeout(120)
    void thatAStopWhileTheFirstPageIsInFlightPublishesNothingAndTheResumeStartsOver() throws Exception {
        String topic = "edge-stop-first-page";
        try (ContentStore contentStore = store()) {
            stopWhileHeld(contentStore, topic, "/pages/items?page=0", () -> true);
            List<String> stopped = RecordedSource.requests(RECORDING);
            assertEquals(List.of(FIRST_PAGE_REQUEST), stopped, "no entry asks for its document");
            assertEquals(List.of(), positions(contentStore, topic));
            assertEquals(List.of(), positions(contentStore, topic + PAGES_SUFFIX));

            assertEquals(WorkerStatus.COMPLETED, run(pages(PAGES, topic, false), contentStore));
            assertEquals(wholeRun(PAGES), requestsFrom(stopped.size()));
            assertEquals(List.of("1001", "1002", "1003", "1004"), positions(contentStore, topic));
            assertEquals(List.of("0", "1"), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // the read-ahead of page 1 is held after page 0 is published and committed
    @Test
    @Timeout(120)
    void thatAStopWhileTheReadAheadIsInFlightKeepsTheCompletePagesAndTheResumeGoesOnAfterThem() throws Exception {
        String topic = "edge-stop-read-ahead";
        try (ContentStore contentStore = store()) {
            stopWhileHeld(contentStore, topic, "/pages/items?page=1", () -> "0".equals(contentStore.lastPosition(topic + PAGES_SUFFIX)));
            List<String> stopped = RecordedSource.requests(RECORDING);
            assertEquals(List.of(
                    "GET /pages/doc/1001", "GET /pages/doc/1002", "GET /pages/doc/1003",
                    FIRST_PAGE_REQUEST, "GET /pages/items?page=1"), requestsFrom(0), "1004 does not ask for its document");
            assertEquals(List.of("1001", "1002", "1003"), positions(contentStore, topic));
            assertEquals(List.of("0"), positions(contentStore, topic + PAGES_SUFFIX));

            assertEquals(WorkerStatus.COMPLETED, run(pages(PAGES, topic, false), contentStore));
            assertEquals(List.of("GET /pages/doc/1004", "GET /pages/items?page=1", "GET /pages/items?page=2"),
                    requestsFrom(stopped.size()), "the resume starts at the page after the last complete page");
            assertEquals(List.of("1001", "1002", "1003", "1004"), positions(contentStore, topic));
            assertEquals(List.of("0", "1"), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // the document of 1002 is held after 1001 is published and 1003 has asked for its document
    @Test
    @Timeout(120)
    void thatAStopWhileAnEntryIsInFlightKeepsTheEntriesBeforeItAndTheResumeFetchesThePageAgain() throws Exception {
        String topic = "edge-stop-entry";
        try (ContentStore contentStore = store()) {
            stopWhileHeld(contentStore, topic, "/pages/doc/1002",
                    () -> "1001".equals(contentStore.lastPosition(topic)) && requested("/pages/doc/1003"));
            List<String> stopped = RecordedSource.requests(RECORDING);
            assertEquals(List.of("GET /pages/doc/1001", "GET /pages/doc/1002", "GET /pages/doc/1003", FIRST_PAGE_REQUEST),
                    requestsFrom(0), "no read-ahead: the page never completed");
            assertEquals(List.of("1001"), positions(contentStore, topic));
            assertEquals(List.of(), positions(contentStore, topic + PAGES_SUFFIX));

            assertEquals(WorkerStatus.COMPLETED, run(pages(PAGES, topic, false), contentStore));
            assertEquals(wholeRun(PAGES), requestsFrom(stopped.size()), "the resume fetches the stopped page again, 1001 too");
            assertEquals(List.of("1001", "1002", "1003", "1004"), positions(contentStore, topic), "each position once, in order");
            assertEquals(List.of("0", "1"), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // ---- shapes no example has ----

    // the list, split into entries that store, publish and then ask for a mark; then a step that asks for the gate
    // (whose answer is the same list) and a Sequence after it
    static GetBuilder sequenceAfterParallel() {
        return get(LIST)
                .url(ORIGIN + SHAPE_LIST)
                .validate(status().success(200))
                .pipe(parallel(jqpath(ITEMS))
                        .variable(POSITION, jqpath(ID))
                        .pipe(addContent(POSITION_EXPRESSION, ITEM))
                        .pipe(publish(POSITION_EXPRESSION))
                        .pipe(execute("mark").inputVariable("id", jqpath(ID))))
                .pipe(execute("gate"))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)));
    }

    static SpecificationBuilder withMarkAndGate(SpecificationBuilder specification) {
        return specification
                .function(get("mark").url(ORIGIN + "/shape/mark/${id}").validate(status().success(200)))
                .function(get("gate").url(ORIGIN + SHAPE_GATE).validate(status().success(200)));
    }

    // the gate is held until both entries have published, so their positions are completed before the Sequence
    // expects them: they are never released, and the run completes with nothing published. A defect, I believe: the
    // order of the steps decides whether the content is published, and the run says COMPLETED.
    @Test
    @Timeout(120)
    void thatEntriesThatPublishBeforeTheSequenceExpectsThemAreNeverPublished() throws Exception {
        String topic = "edge-sequence-after-parallel";
        RecordedSource.reset(RECORDING);
        RecordedSource.hold(RECORDING, "GET", SHAPE_GATE);
        try (ContentStore contentStore = store()) {
            Running running = start(withMarkAndGate(Specification.start(SPECIFICATION, "sequence after parallel", LIST)
                    .configure(context().topic(topic))
                    .function(sequenceAfterParallel())), contentStore);
            try {
                assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the gate is asked for");
                await(() -> requested("/shape/mark/1001") && requested("/shape/mark/1002"), "both entries have published");
            } finally {
                RecordedSource.release(RECORDING);
            }
            awaitEnd(running);

            assertEquals(WorkerStatus.COMPLETED, running.status().get());
            assertNull(running.failure().get());
            assertEquals(List.of(), positions(contentStore, topic), "nothing is published");
        }
    }

    // the same shape as the page of a paginate: the page is not end of stream (its NextPage gives a next page), and
    // its page context has no expected positions, as the Parallel made it before the Sequence ran. Completing the page
    // throws a NullPointerException, which fails the run. A defect, I believe.
    @Test
    @Timeout(120)
    void thatASequenceAfterTheParallelOfAPageFailsTheRun() throws Exception {
        String topic = "edge-sequence-after-parallel-page";
        RecordedSource.reset(RECORDING);
        RecordedSource.hold(RECORDING, "GET", SHAPE_GATE);
        try (ContentStore contentStore = store()) {
            Running running = start(withMarkAndGate(Specification.start(SPECIFICATION, "sequence after parallel in a page", LOOP)
                    .configure(context().topic(topic))
                    .function(paginate(LOOP)
                            .variable(FROM_PAGE, "0")
                            .addPageContent(FROM_PAGE)
                            .iterate(execute(LIST))
                            .until(whenVariableIsNull(NEXT)))
                    .function(sequenceAfterParallel()
                            .pipe(nextPage().output(NEXT, jqpath(".items[0].id")))
                            .returnVariables(NEXT))), contentStore);
            try {
                assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the gate is asked for");
                await(() -> requested("/shape/mark/1001") && requested("/shape/mark/1002"), "both entries have published");
            } finally {
                RecordedSource.release(RECORDING);
            }
            awaitEnd(running);

            assertEquals(WorkerStatus.FAILED, running.status().get());
            assertInstanceOf(NullPointerException.class, running.failure().get(), () -> chain(running.failure().get()).toString());
            assertEquals(List.of(GET + SHAPE_GATE, GET + SHAPE_LIST, "GET /shape/mark/1001", "GET /shape/mark/1002"), requestsFrom(0));
            assertEquals(List.of(), positions(contentStore, topic));
            assertEquals(List.of(), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // a function that splits a list into entries that are stored and published
    static GetBuilder listed(String id, String target) {
        return get(id)
                .url(ORIGIN + target)
                .validate(status().success(200))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                .pipe(parallel(jqpath(ITEMS))
                        .variable(POSITION, jqpath(ID))
                        .pipe(addContent(POSITION_EXPRESSION, ITEM))
                        .pipe(publish(POSITION_EXPRESSION)));
    }

    // one page with two targets, each a list of two entries; the page is the last one (nothing sets "next"). The
    // positions of both are published in the order of the targets, and the page committed is the second target's
    // answer: the first target's page document is replaced. The read-ahead threshold is above the page's positions,
    // so each target's Sequence starts a read-ahead, which the until condition then skips.
    @Test
    @Timeout(120)
    void thatAPaginateWithTwoTargetsPublishesBothAndCommitsTheSecondTargetsPage() throws Exception {
        String topic = "edge-two-targets";
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            assertEquals(WorkerStatus.COMPLETED, run(Specification.start(SPECIFICATION, "two targets", LOOP)
                    .configure(context().topic(topic))
                    .function(paginate(LOOP)
                            .variable(FROM_PAGE, "0")
                            .addPageContent(FROM_PAGE)
                            .iterate(execute(LIST))
                            .iterate(execute("other"))
                            .prefetchThreshold(100)
                            .until(whenVariableIsNull(NEXT)))
                    .function(listed(LIST, SHAPE_LIST))
                    .function(listed("other", "/shape/other-list")), contentStore));

            assertEquals(List.of(GET + SHAPE_LIST, "GET /shape/other-list"), RecordedSource.requests(RECORDING));
            assertEquals(List.of("1001", "1002", "2001", "2002"), positions(contentStore, topic));
            String pages = StreamSnapshot.read(contentStore, topic + PAGES_SUFFIX);
            assertEquals(List.of("position 0"), lines(pages, POSITION_LINE));
            List<String> manifests = lines(pages, "  manifest ");
            assertEquals(1, manifests.size(), pages);
            assertTrue(manifests.getFirst().contains("/shape/other-list"), () -> "the second target's page: " + pages);
        }
    }

    // a page with two Sequence steps over the same entries: with the default read-ahead threshold (0), the second
    // tells the read-ahead of a page that is not pending, which throws; the entries never fan out and the run fails
    @Test
    @Timeout(120)
    void thatAPageWithTwoSequencesFailsTheRun() throws Exception {
        String topic = "edge-two-sequences-page";
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            Running running = start(Specification.start(SPECIFICATION, "two sequences in a page", LOOP)
                    .configure(context().topic(topic))
                    .function(paginate(LOOP)
                            .variable(FROM_PAGE, "0")
                            .iterate(execute(LIST))
                            .until(whenVariableIsNull(NEXT)))
                    .function(twoSequences()), contentStore);
            awaitEnd(running);

            assertEquals(WorkerStatus.FAILED, running.status().get());
            assertEquals(List.of("CompletionException: java.lang.IllegalStateException: count-after-decrement < 0",
                    "IllegalStateException: count-after-decrement < 0"), chain(running.failure().get()));
            assertEquals(List.of(GET + SHAPE_LIST), RecordedSource.requests(RECORDING));
            assertEquals(List.of(), positions(contentStore, topic));
        }
    }

    static GetBuilder twoSequences() {
        return get(LIST)
                .url(ORIGIN + SHAPE_LIST)
                .validate(status().success(200))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                .pipe(parallel(jqpath(ITEMS))
                        .variable(POSITION, jqpath(ID))
                        .pipe(addContent(POSITION_EXPRESSION, ITEM))
                        .pipe(publish(POSITION_EXPRESSION)));
    }

    // the same two sequences outside a paginate: each position is expected twice and published once, and the second
    // expectations are never met; the run completes
    @Test
    @Timeout(120)
    void thatTwoSequencesOutsideAPaginatePublishEachPositionOnce() throws Exception {
        String topic = "edge-two-sequences";
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            assertEquals(WorkerStatus.COMPLETED, run(Specification.start(SPECIFICATION, "two sequences", LIST)
                    .configure(context().topic(topic))
                    .function(twoSequences()), contentStore));

            assertEquals(List.of("1001", "1002"), positions(contentStore, topic));
        }
    }

    // a NextPage after the Parallel gives the same run as before it: every page, every entry once, in order
    @Test
    @Timeout(120)
    void thatANextPageAfterTheParallelPagesAsBeforeIt() throws Exception {
        String topic = "edge-next-page-after-parallel";
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            assertEquals(WorkerStatus.COMPLETED, run(pages(PAGES, topic, true), contentStore));

            assertEquals(wholeRun(PAGES), requestsFrom(0));
            assertEquals(List.of("1001", "1002", "1003", "1004"), positions(contentStore, topic));
            assertEquals(List.of("0", "1"), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // a page lists 1001 twice (items a and c). The third entry is held until 1001 and 1002 are published; then it
    // stores and publishes 1001 again: the stream has 1001 twice, each with its own item. A defect, I believe: a
    // position is in the stream more than once.
    @Test
    @Timeout(120)
    void thatAPositionTwiceInAPageIsPublishedTwice() throws Exception {
        String topic = "edge-duplicates";
        RecordedSource.reset(RECORDING);
        RecordedSource.hold(RECORDING, "GET", "/shape/doc/c");
        try (ContentStore contentStore = store()) {
            Running running = start(Specification.start(SPECIFICATION, "a position twice", LIST)
                    .configure(context().topic(topic))
                    .function(get(LIST)
                            .url(ORIGIN + "/shape/duplicates")
                            .validate(status().success(200))
                            .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                            .pipe(parallel(jqpath(ITEMS))
                                    .variable(POSITION, jqpath(ID))
                                    .pipe(execute(DOC).inputVariable("name", jqpath(".name")))
                                    .pipe(addContent(POSITION_EXPRESSION, ITEM))
                                    .pipe(publish(POSITION_EXPRESSION))))
                    .function(get(DOC).url(ORIGIN + "/shape/doc/${name}").validate(status().success(200))), contentStore);
            try {
                assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the third entry asks for its document");
                await(() -> "1002".equals(contentStore.lastPosition(topic)), "1001 and 1002 are published");
            } finally {
                RecordedSource.release(RECORDING);
            }
            awaitEnd(running);

            assertEquals(WorkerStatus.COMPLETED, running.status().get());
            String snapshot = StreamSnapshot.read(contentStore, topic);
            assertEquals(List.of("position 1001", "position 1002", "position 1001"), lines(snapshot, POSITION_LINE));
            List<String> items = lines(snapshot, "  content item ");
            assertEquals(3, items.size(), snapshot);
            assertNotEquals(items.get(0), items.get(2), "each 1001 holds its own item");
        }
    }
}
