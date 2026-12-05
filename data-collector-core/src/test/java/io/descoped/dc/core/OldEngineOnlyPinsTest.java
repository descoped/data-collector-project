package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.node.builder.GetBuilder;
import io.descoped.dc.api.node.builder.ParallelBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.MaskinportenSimulator;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.headerClaims;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.jwt;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The old engine only: pins of shapes that the text of a specification cannot say, so they run only on today's engine,
 * built with today's node builders, and go when it goes. Each test drives whole runs against a made-up recording,
 * recorded/edges, and looks only at what comes out: the requests the source saw, the topic and its page topic, the
 * status the worker observers hear and the failure the caller gets. The tests of EngineEdgePinsTest that the text can
 * say are written there, as text.
 *
 * What keeps each shape out of the text:
 * - A Sequence after the Parallel (two tests): the lowering always puts an items step's Sequence before its
 *   Parallel, so no text has one after it.
 * - A paginate with two targets: the text has one call in a paginate, its last line; a second call is the parser's
 *   syntax.expected ("expected '}' after the call, the last line of a paginate").
 * - Two sequences in a function, in a page or outside a paginate (two tests): two items steps in one request are the
 *   checks' check.more-than-one-items ("The function list has more than one items step"); and two items steps would
 *   be two Sequences and two Parallels, not two Sequences and one Parallel.
 * - A NextPage after the Parallel: the lowering puts the NextPage between the Sequence and the Parallel whatever the
 *   order of the text; EngineEdgePinsTest#thatANextAfterTheItemsPagesAsBeforeThem runs the text with the next after
 *   the items.
 * - A function with a Sequence and a Parallel called from a Parallel entry (the half of EngineShapePinsTest's N5 pin
 *   that is not text): an items step reached from inside another items step is the checks' check.nested-items ("An
 *   items step is reached inside another items step or an each step, through the calls on its path").
 * - A JWT grant without a time to live (the one of JwtGrantPinTest that is not text): an identity without ttl is the
 *   reader's model.missing-line ("... has no 'ttl' line").
 * - A position whose template has text around its expression, p-${position} (from ExpressionCallSitePinsTest): the
 *   text has no position template, the lowering always publishes at ${position}, the value of the items' key query,
 *   so nothing in a text reaches the rule that a position keeps the value of its first ${} only.
 * - A state name that is an expression, ${'key-' + position} (from AddContentHandlerTest): a state name is a
 *   data-name, a name or a plain string; an expression in it is the parser's syntax.expression-in-name ("a name
 *   written as a string holds an expression"), and ${...} there is its syntax.expected.
 * - A state value that is a number and not text, 10 (in the same test): a state value of the text is a template, so
 *   ${10} is stored as the text "10", where the node stored the number.
 * - A binding with an empty name (from CompiledQueriesTest): a binding's name in the text is a name, never empty, and
 *   the model's query refuses a blank one ("bindings is blank").
 */
@ExtendWith(TestServerExtension.class)
class OldEngineOnlyPinsTest {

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
    static final String SHAPE_LIST = "/shape/list";
    static final String SHAPE_GATE = "/shape/gate";
    static final String OUTER = "outer";
    static final String BUNDLE = "test-certs";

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
        }, "old-engine-pin-run");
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

    // pages of 3, 1 and 0 entries, under /<prefix>; each entry asks for its document, then stores its item and
    // publishes it. A run resumes at the page after the last complete page, and reads ahead only once every entry of
    // the page is published (prefetchThreshold 1). The NextPage step is after the Parallel.
    static SpecificationBuilder pages(String prefix, String topic) {
        ParallelBuilder entries = parallel(jqpath(ITEMS))
                .variable(POSITION, jqpath(ID))
                .pipe(execute(DOC).inputVariable("id", jqpath(ID)))
                .pipe(addContent(POSITION_EXPRESSION, ITEM))
                .pipe(publish(POSITION_EXPRESSION));
        GetBuilder page = get(PAGE)
                .url(ORIGIN + "/" + prefix + "/items?page=${fromPage}")
                .validate(status().success(200))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)));
        page.pipe(entries).pipe(nextPage().output(NEXT_PAGE, eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")));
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
            assertEquals(WorkerStatus.COMPLETED, run(pages(PAGES, topic), contentStore));

            assertEquals(wholeRun(PAGES), requestsFrom(0));
            assertEquals(List.of("1001", "1002", "1003", "1004"), positions(contentStore, topic));
            assertEquals(List.of("0", "1"), positions(contentStore, topic + PAGES_SUFFIX));
        }
    }

    // ---- moved from EngineShapePinsTest and JwtGrantPinTest ----

    // what addContent stores is decided by the path to it (N5, X14): the function that stores the item under a
    // paginate (EngineShapePinsTest#thatAStoreUnderAPaginateStoresTheItem) stores the whole answer when an entry of
    // another list reaches it through an execute. Each of its positions holds the same bytes, the whole list.
    @Test
    @Timeout(120)
    void thatAFunctionWithItemsCalledFromAnEntryStoresTheWholeAnswer() throws Exception {
        String topic = "n5-parallel";
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            assertEquals(WorkerStatus.COMPLETED, run(Specification.start(SPECIFICATION, "list under a parallel entry", OUTER)
                    .configure(context().topic(topic))
                    .function(get(OUTER)
                            .url(ORIGIN + "/shape/outer")
                            .validate(status().success(200))
                            .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                            .pipe(parallel(jqpath(ITEMS))
                                    .variable(POSITION, jqpath(ID))
                                    .pipe(addContent(POSITION_EXPRESSION, OUTER))
                                    .pipe(execute(LIST))
                                    .pipe(publish(POSITION_EXPRESSION))))
                    .function(listed(LIST, SHAPE_LIST)), contentStore));

            String snapshot = StreamSnapshot.read(contentStore, topic);
            assertEquals(List.of("position 2001", "position 1001", "position 1002"), lines(snapshot, POSITION_LINE));
            List<String> entries = lines(snapshot, "  content item ");
            assertEquals(2, entries.size(), snapshot);
            assertTrue(entries.stream().allMatch(line -> line.endsWith(" 44 bytes")), () -> "each entry is the whole list: " + entries);
            assertEquals(entries.get(0), entries.get(1), "both positions hold the same bytes");
            assertEquals(2, lines(snapshot, "  manifest ").stream()
                    .filter(line -> line.contains("\"content-key\":\"item\"") && line.contains("\"resource-type\":\"document\""))
                    .count(), snapshot);
        }
    }

    // a JWT grant whose identity has no time to live (F10) is not sent: the run fails before the token endpoint is
    // asked
    @Test
    @Timeout(120)
    void thatAGrantWithoutTimeToLiveIsNotSent(@TempDir Path scanDir) throws Exception {
        TestCertificates.pemBundle(scanDir, BUNDLE, TestCertificates.generate("dc-jwt-test"));
        Simulator.maskinporten().reset();
        Worker worker = Worker.newBuilder()
                .specification(Specification.start("JWT-GRANT", "JWT grant", "maskinporten-jwt-grant")
                        .configure(context().topic("jwt-grant").variable("clientId", "00000000-0000-0000-0000-000000000001"))
                        .configure(security().identity(jwt("maskinporten", headerClaims().alg("RS256").x509CertChain(BUNDLE),
                                claims().audience("https://ver2.maskinporten.no/").issuer("${clientId}").claim("scope", "test:scope/one"))))
                        .function(post("maskinporten-jwt-grant")
                                .url("https://ver2.maskinporten.no/token/v1/token")
                                .data(bodyPublisher().urlEncoded(jwtToken()
                                        .identityId("maskinporten")
                                        .bindTo("JWT_GRANT")
                                        .token("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}")))
                                .validate(status().success(200))))
                .configuration(Map.of("data.collector.http.hostMapping",
                        Simulator.hostMapping(testServer, "https://ver2.maskinporten.no", MaskinportenSimulator.NAME)))
                .buildCertificateFactory(scanDir, BUNDLE)
                .build();

        assertThrows(RuntimeException.class, worker::run);

        assertEquals(List.of(), Simulator.maskinporten().grants());
        assertEquals(List.of(), Simulator.maskinporten().refusals());
    }

    // the recording of the call site pins, moved here from ExpressionCallSitePinsTest
    static final String PINS_RECORDING = "pins";

    // a run against the recording of the call site pins on a store of its own; what it published to the topic
    String pinsSnapshot(SpecificationBuilder specification, String topic) throws Exception {
        RecordedSource.reset(PINS_RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, ORIGIN, PINS_RECORDING));
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(specification)
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            return StreamSnapshot.read(contentStore, topic);
        }
    }

    // moved unchanged from ExpressionCallSitePinsTest (plan row 0.5a), which pins the rest of it as text: a position,
    // in addContent and in publish, keeps only the value of the first ${} of its template
    @Test
    void thatEachCallSiteUsesItsExpressionMethod() throws Exception {
        String snapshot = pinsSnapshot(Specification.start("PINS", "call sites", "items")
                .configure(context()
                        .topic("pins")
                        .header("x-pin", "${a}-${a}")
                        .variable("a", "A")
                        .variable("first", "1")
                        .variable("second", "2"))
                .function(get("items")
                        .url("https://api.example.test/items/${first}-${second}")
                        .header("x-node", "${a}-${a}")
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("p-${position}", "key-${a}"))
                                .pipe(publish("p-${position}")))), "pins");

        assertEquals(List.of("GET /items/1-2"), RecordedSource.requests(PINS_RECORDING),
                "the URL: every ${} replaced");
        assertEquals(List.of("position 1001", "position 1002"), lines(snapshot, "position "),
                "addContent and publish: the value of the first ${} only, the p- dropped");
        assertEquals(2, lines(snapshot, "  content key-A ").size(), "the content key: every ${} replaced, text kept");
        List<String> manifests = lines(snapshot, "  manifest ");
        assertEquals(2, manifests.size());
        assertTrue(manifests.stream().allMatch(line -> line.contains("\"x-node\":\"A-A\"")),
                () -> "a function's header: every ${} replaced, text kept: " + manifests.getFirst());
        assertTrue(manifests.stream().allMatch(line -> line.contains("\"x-pin\":\"A-A\"")),
                () -> "a specification's header: every ${} replaced, text kept: " + manifests.getFirst());
    }

    // moved unchanged from AddContentHandlerTest, whose run with a state name the text can say is
    // RunPinsTest#thatTheStateOfAStoreIsFilledForEachItem: each entry's state is filled for the entry, its name too
    @Test
    void thatStoredStateIsEvaluatedForEachEntry() {
        RecordingContentStore contentStore = new RecordingContentStore(
                ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", Map.of()));

        Worker.newBuilder()
                .specification(Specification.start("test", "page", "page")
                        .configure(context().topic("topic"))
                        .function(get("page")
                                .url(testServer.testURL("/api/events?position=1&pageSize=3"))
                                .pipe(sequence(xpath("/feed/entry"))
                                        .expected(xpath("/entry/id")))
                                .pipe(parallel(xpath("/feed/entry"))
                                        .variable("position", xpath("/entry/id"))
                                        .pipe(addContent("${position}", "entry")
                                                .storeState("${'key-' + position}", "${position}")
                                                .storeState("constant", 10))
                                        .pipe(publish("${position}")))))
                .contentStore(contentStore)
                .header("Accept", "application/xml")
                .build()
                .run();

        assertEquals(Set.of("1", "2", "3"), contentStore.stateByPosition.keySet());
        assertEquals(Map.of("key-2", "2", "constant", 10), contentStore.stateByPosition.get("2"));
    }

    // moved from CompiledQueriesTest, whose binding name a-b the text can say: a binding with an empty name refuses
    // the specification with the name a query cannot read
    @Test
    void thatABindingWithAnEmptyNameIsOneDiagnostic() {
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(Specification.start("QUERIES", "queries", "start")
                .configure(context().topic("queries"))
                .function(get("start")
                        .url(ORIGIN + "/items")
                        .pipe(sequence(jqpath(".items[] | select(.path == $root)").bind("root").bind("a-b", "root").bind("", "root"))
                                .expected(jqpath(ID))))
                .end());

        List<Diagnostic> diagnostics = assertThrows(PlanException.class, builder::build).diagnostics();

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("query.binding-name", diagnostics.getFirst().code());
        assertEquals("start#0:splitToListQuery", diagnostics.getFirst().address().toString());
        assertEquals("bindings", diagnostics.getFirst().field());
        assertEquals("A query reads a binding as $name, so its name is a letter or an underscore, then letters, digits"
                + " and underscores: [a-b, ]", diagnostics.getFirst().message());
    }

    /*
     * Records the state each entry is buffered with, and leaves the rest to the discarding store.
     */
    static class RecordingContentStore implements ContentStore {

        final ContentStore delegate;
        final Map<String, Map<String, Object>> stateByPosition = new ConcurrentHashMap<>();

        RecordingContentStore(ContentStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public void lock(String topic) {
            delegate.lock(topic);
        }

        @Override
        public void unlock(String topic) {
            delegate.unlock(topic);
        }

        @Override
        public ContentStream contentStream() {
            return delegate.contentStream();
        }

        @Override
        public String lastPosition(String topic) {
            return delegate.lastPosition(topic);
        }

        @Override
        public Set<String> contentKeys(String topic, String position) {
            return delegate.contentKeys(topic, position);
        }

        @Override
        public void addPaginationDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
            delegate.addPaginationDocument(topic, position, contentKey, content, httpRequestInfo);
        }

        @Override
        public void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo, Map<String, Object> state) {
            stateByPosition.put(position, Map.copyOf(state));
            delegate.bufferPaginationEntryDocument(topic, position, contentKey, content, httpRequestInfo, state);
        }

        @Override
        public void bufferDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
            delegate.bufferDocument(topic, position, contentKey, content, httpRequestInfo);
        }

        @Override
        public void publish(String topic, String... position) {
            delegate.publish(topic, position);
        }

        @Override
        public void discard(String topic, String... position) {
            delegate.discard(topic, position);
        }

        @Override
        public void discard(String topic) {
            delegate.discard(topic);
        }

        @Override
        public ContentStoreLimits limits() {
            return delegate.limits();
        }

        @Override
        public HealthContentStreamMonitor monitor() {
            return delegate.monitor();
        }

        @Override
        public void closeTopic(String topic) {
            delegate.closeTopic(topic);
        }

        @Override
        public boolean isClosed() {
            return delegate.isClosed();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
