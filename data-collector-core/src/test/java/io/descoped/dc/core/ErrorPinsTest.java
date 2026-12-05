package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what today's engine does on an error (group D of the engine inventory, and I3), written as text on
 * EngineCase. Each pins what the engine does, also where that looks wrong; a test of an odd behaviour (X1 to X33 of
 * the inventory) carries the tag "odd" and names its id.
 *
 * The feed of most tests: page 0 has the items 1001, 1002 and 1003, page 1 the items 2001, 2002 and 2003, page 2 none.
 * Each item asks for its document; the document of 1002 is always refused (404), so its item fails after three
 * attempts (the case naps 0 ms between attempts).
 */
@ExtendWith(TestServerExtension.class)
class ErrorPinsTest {

    static final String TOPIC = "errors";
    static final String PAGES_TOPIC = TOPIC + "-pages";
    static final String GET = "GET";
    static final String THREADS = "data.collector.worker.threads";
    static final String FIRST = "1001";
    static final String DOC_1001 = "/doc/1001";
    static final String DOC_1002 = "/doc/1002";
    static final String DOC_1003 = "/doc/1003";
    static final String DOC_2001 = "/doc/2001";
    static final String PAGE_0 = "/items?page=0";
    static final String PAGE_1 = "/items?page=1";
    static final String PAGE_2 = "/items?page=2";
    static final String DOC = """
            {"doc": true}""";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final Map<String, String> PAGES = Map.of(
            PAGE_0, """
                    {"items": [{"id": "1001"}, {"id": "1002"}, {"id": "1003"}], "next": "1"}""",
            PAGE_1, """
                    {"items": [{"id": "2001"}, {"id": "2002"}, {"id": "2003"}], "next": "2"}""",
            PAGE_2, """
                    {"items": []}""");
    static final String MISSING = "/missing";
    static final String PART_B = "/part/b";
    static final String START = "/start";
    static final String THE_RUN_FAILS = "the run fails";

    // the feed, read ahead as the blank says; each item asks for its document, then stores itself
    static final String PAGINATE = """
            specification ERRORS "errors" {
              topic "errors"
              var nextPage = "0"

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                read-ahead %d
                keep-pages
                call page()
              }

              get page "https://source.test/items?page=${fromPage}" {
                items jq '.items[]' key jq '.id' {
                  call doc(id = jq '.id')
                  store item
                }
                next nextPage = jq '.next'
              }

              get doc "https://source.test/doc/${id}" {
              }
            }
            """;

    @Inject
    TestServer testServer;

    // a page of the map, a document, or 404; the document of 1002 is refused
    static Answer feed(Received request, Map<String, String> pages) {
        String page = pages.get(request.target());
        if (page != null) {
            return Answer.json(page);
        }
        if (DOC_1002.equals(request.path())) {
            return Answer.json(404, NOT_FOUND);
        }
        return request.path().startsWith("/doc/") ? Answer.json(DOC) : Answer.json(404, NOT_FOUND);
    }

    EngineCase feedCase(Map<String, String> pages, int threads) {
        EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, Integer.toString(threads));
        engineCase.source().script(request -> feed(request, pages));
        return engineCase;
    }

    static long count(EngineCase engineCase, String target) {
        return engineCase.source().lines().stream().filter((GET + " " + target)::equals).count();
    }

    static List<String> sorted(EngineCase engineCase) {
        return engineCase.source().lines().stream().sorted().toList();
    }

    static List<String> get(String... targets) {
        return Arrays.stream(targets).map(target -> GET + " " + target).toList();
    }

    // D8: 1001's document is held until 1002 is refused three times and 1003 has its document. 1001 is published
    // although its page has failed; 1003, which finished first, is not; the page is not kept. Four threads: the page
    // and its three items at once, so 1003 runs while 1001 is held. On the engine that runs the model (D8 in
    // docs/new-engine.md), the failure of 1002 cancels 1001's request in flight: the run ends while the source still
    // holds it, and nothing is published
    @Test
    @Timeout(120)
    void thatAnItemBeforeTheFailedOneThatFinishesAfterTheFailureIsPublished() throws Exception {
        try (EngineCase engineCase = feedCase(PAGES, 4)) {
            ScriptedSource.Hold first = engineCase.source().hold(GET, DOC_1001);
            EngineCase.Run run = engineCase.start(PAGINATE.formatted(1));
            if (EngineCase.onTheModelEngine()) {
                assertAFailureCancelsTheRequestsInFlight(engineCase, run, first);
                return;
            }
            try {
                assertTrue(first.awaitArrived(20, TimeUnit.SECONDS), "1001 asks for its document");
                EngineCase.await(() -> count(engineCase, DOC_1002) == 3 && count(engineCase, DOC_1003) == 1,
                        "1002 is refused three times and 1003 has asked for its document");
            } finally {
                first.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(FIRST), engineCase.positions(TOPIC), "1001 is published, 1003 is not");
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC), "the failed page is not kept");
            assertEquals(get(DOC_1001, DOC_1002, DOC_1002, DOC_1002, DOC_1003, PAGE_0), sorted(engineCase));
        }
    }

    // the engine that runs the model: the run ends while 1001 is held, and in a window after the end (bounded, as
    // ConcurrencyPinsTest's) the source gets no request
    static void assertNothingIsSentAfterAFailure(EngineCase engineCase, EngineCase.Run run, ScriptedSource.Hold first,
                                                 ScriptedSource.Hold readAhead) throws InterruptedException {
        Ending ending;
        try {
            assertTrue(first.awaitArrived(20, TimeUnit.SECONDS), "1001 asks for its document");
            ending = run.awaitEnd();
            int atEnd = engineCase.source().lines().size();
            ConcurrencyPinsTest.window();
            assertEquals(atEnd, engineCase.source().lines().size(), "no request after the end");
        } finally {
            first.release();
            readAhead.release();
        }
        assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
        assertEquals(3, count(engineCase, DOC_1002));
        assertEquals(List.of(), engineCase.positions(TOPIC), "nothing is published");
        assertEquals(List.of(), engineCase.positions(PAGES_TOPIC));
    }

    // the engine that runs the model: 1002 is refused three times while 1001 is held, and the run ends without the
    // release; 1003 may have asked for its document before the failure, once at most
    static void assertAFailureCancelsTheRequestsInFlight(EngineCase engineCase, EngineCase.Run run, ScriptedSource.Hold first)
            throws InterruptedException {
        Ending ending;
        try {
            assertTrue(first.awaitArrived(20, TimeUnit.SECONDS), "1001 asks for its document");
            ending = run.awaitEnd();
        } finally {
            first.release();
        }
        assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
        assertEquals(List.of(), engineCase.positions(TOPIC), "nothing is published");
        assertEquals(List.of(), engineCase.positions(PAGES_TOPIC), "the failed page is not kept");
        assertEquals(3, count(engineCase, DOC_1002));
        assertTrue(count(engineCase, DOC_1003) <= 1);
        assertEquals(get(DOC_1001, DOC_1002, DOC_1002, DOC_1002, PAGE_0),
                sorted(engineCase).stream().filter(line -> !line.endsWith(DOC_1003)).toList());
    }

    // D7: one thread runs the page and then its five items one after the other, so the order of the requests is
    // fixed; 1002 fails, and the items after it run no step: they ask for no document
    @Test
    @Timeout(120)
    void thatTheItemsAfterAFailedOneRunNoStepOnOneThread() throws Exception {
        Map<String, String> fivePages = Map.of(PAGE_0, """
                {"items": [{"id": "1001"}, {"id": "1002"}, {"id": "1003"}, {"id": "1004"}, {"id": "1005"}], "next": "1"}""");
        try (EngineCase engineCase = feedCase(fivePages, 1)) {
            Ending ending = engineCase.run(PAGINATE.formatted(1));

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(PAGE_0, DOC_1001, DOC_1002, DOC_1002, DOC_1002), engineCase.source().lines(),
                    "1003, 1004 and 1005 ask for nothing");
            assertEquals(List.of(FIRST), engineCase.positions(TOPIC));
        }
    }

    // D9, X23: two threads, read-ahead 10, so that what is queued is certain: one thread holds 1001 while the other
    // runs 1002 (which fails), skips 1003, fetches the read-ahead page 1, queues its items and holds 2001. When 1001 is released, its page has failed
    // and the run fails, but the pool still runs what is queued: 2002 and 2003 ask for their documents and page 2 is
    // fetched, after the release (three requests). Nothing after 1001 is published. 2001 is never released: the pool
    // waits 5 s for it, then interrupts it, so the run ends at least 5 s after the release. On the engine that runs
    // the model (X23 in docs/new-engine.md), the failure cancels everything at once: the run ends while 1001 is held,
    // nothing is published, and the source gets no request after the end
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatThePoolStillRunsWhatIsQueuedForFiveSecondsAfterAFailure() throws Exception {
        try (EngineCase engineCase = feedCase(PAGES, 2)) {
            ScriptedSource.Hold first = engineCase.source().hold(GET, DOC_1001);
            ScriptedSource.Hold readAhead = engineCase.source().hold(GET, DOC_2001);
            EngineCase.Run run = engineCase.start(PAGINATE.formatted(10));
            if (EngineCase.onTheModelEngine()) {
                assertNothingIsSentAfterAFailure(engineCase, run, first, readAhead);
                return;
            }
            Instant released;
            try {
                assertTrue(first.awaitArrived(20, TimeUnit.SECONDS), "1001 asks for its document");
                assertTrue(readAhead.awaitArrived(20, TimeUnit.SECONDS), "2001 asks for its document");
                released = Instant.now();
            } finally {
                first.release();
            }
            Ending ending = run.awaitEnd();
            Duration ended = Duration.between(released, Instant.now());

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            List<String> before = engineCase.source().requests().stream().filter(request -> request.at().isBefore(released)).map(Received::line).toList();
            assertEquals(get(DOC_1001, DOC_1002, DOC_1002, DOC_1002, DOC_2001, PAGE_0, PAGE_1), before.stream().sorted().toList(),
                    "before the release: 1003 runs no step, the read-ahead page is fetched and 2001 asks for its document");
            assertEquals(get(PAGE_0, DOC_1002, DOC_1002, DOC_1002, PAGE_1, DOC_2001),
                    before.stream().filter(line -> !line.endsWith(DOC_1001)).toList(),
                    "the thread that does not hold 1001 sends its requests in this order");
            assertEquals(get("/doc/2002", "/doc/2003", PAGE_2),
                    engineCase.source().requests().stream().filter(request -> !request.at().isBefore(released)).map(Received::line).sorted().toList(),
                    "after the release, the queued tasks still send their requests");
            assertEquals(List.of(FIRST), engineCase.positions(TOPIC), "nothing after 1001 is published");
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC));
            assertTrue(ended.compareTo(Duration.ofSeconds(5)) >= 0, () -> "the pool waits 5 s for the held item: " + ended);
            readAhead.release();
        }
    }

    // I3: one part of an item is refused (404): the each fails the item, and the item fails the run. The item is
    // one, and it walks its parts in order on its thread, so the order of the requests is fixed
    @Test
    @Timeout(120)
    void thatAFailedStepInAnEachFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/list" -> Answer.json("""
                        {"items": [{"id": "1", "parts": [{"name": "a"}, {"name": "b"}]}]}""");
                case "/part/a" -> Answer.json(DOC);
                default -> Answer.json(404, NOT_FOUND);
            });
            Ending ending = engineCase.run("""
                    specification ERRORS "a part refused" {
                      topic "errors"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          each jq '.parts[]' {
                            call part(name = jq '.name')
                          }
                        }
                      }

                      get part "https://source.test/part/${name}" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get("/list", "/part/a", PART_B, PART_B, PART_B), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // D14, X29: a filled URL that is not a URI (a space) fails the step before any request, without retries
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnInvalidUrlFailsAtOnceWithoutARequest() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "an invalid URL" {
                      topic "errors"
                      var q = "a b"

                      get search "https://source.test/search?q=${q}" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(), engineCase.source().lines(), "no request");
            assertEquals(List.of("IllegalArgumentException", "URISyntaxException"), ending.kinds(), ending.causes()::toString);
        }
    }

    // D16: accept 404 when an XPath query finds a value; the 404 has an empty body, which the query cannot parse.
    // Each attempt fails on the parse, is retried, and the run fails with the parse error as the cause
    @Test
    @Timeout(120)
    void thatAnAcceptWhenThatCannotParseTheBodyFailsEachAttempt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.text(404, ""));
            Ending ending = engineCase.run("""
                    specification ERRORS "accept when on an empty body" {
                      topic "errors"

                      get missing "https://source.test/missing" {
                        accept 200
                        accept 404 when xpath '/error/code' is "gone"
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(MISSING, MISSING, MISSING), engineCase.source().lines(), "three attempts");
            assertEquals(List.of("IllegalStateException", "QueryException", "SAXParseException"), ending.kinds(),
                    "the last attempt's parse error is the cause: " + ending.causes());
            assertEquals("QueryException: Error parsing 0 bytes", ending.causes().get(1));
        }
    }

    // D18: require checks presence: a call that requires a name nobody set fails before it runs
    @Test
    @Timeout(120)
    void thatACallThatRequiresAMissingNameFails() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "require" {
                      topic "errors"

                      get start "https://source.test/start" {
                        call next-one() require token
                      }

                      get next-one "https://source.test/next" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(START), engineCase.source().lines());
            assertEquals(List.of("ExecutionException: Required input variable: 'token' NOT found!"), ending.causes());
        }
    }

    // D18: a name that is set to null is present, so the require passes: the called function runs (its URL does not
    // read the name) and the run completes
    @Test
    @Timeout(120)
    void thatARequireOfANameSetToNullPasses() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "require a null" {
                      topic "errors"

                      get start "https://source.test/start" {
                        call next-one(token = jq '.token') require token
                      }

                      get next-one "https://source.test/next" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status(), "the token is null, and present");
            assertEquals(get(START, "/next"), engineCase.source().lines());
        }
    }

    // D19, X26: an each split with XPath fails the item with a ClassCastException (each walks JSON lists only)
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnEachSplitWithXPathFails() throws Exception {
        // on the engine that runs the model (X26 in docs/new-engine.md), each walks XPath too: the part is asked for
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "/feed".equals(request.path())
                    ? Answer.xml("<feed><entry><id>1</id><part>a</part></entry></feed>")
                    : Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "each with xpath" {
                      topic "errors"

                      get feed "https://source.test/feed" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                          each xpath '/entry/part' {
                            call part()
                          }
                        }
                      }

                      get part "https://source.test/part" {
                      }
                    }
                    """);

            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                assertEquals(get("/feed", "/part"), engineCase.source().lines());
                assertEquals(List.of("1"), engineCase.positions(TOPIC));
                return;
            }
            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get("/feed"), engineCase.source().lines(), "no part is asked for");
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("ClassCastException")), ending.causes()::toString);
        }
    }

    // D20, X27: jq needs an object at the top of a document: a page that is an array fails its split
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAJqSplitOfAnArrayFails() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    [{"id": "1"}, {"id": "2"}]"""));
            Ending ending = engineCase.run("""
                    specification ERRORS "an array" {
                      topic "errors"

                      get list "https://source.test/list" {
                        items jq '.[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("ClassCastException")), ending.causes()::toString);
        }
    }

    // D21, X28: an XPath next that finds nothing fails the page, where jq would give null and end the paginate. The
    // next is evaluated before the items fan out, so nothing is published
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnXPathNextThatFindsNothingFailsThePage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.xml("<feed><entry><id>1</id></entry></feed>"));
            Ending ending = engineCase.run("""
                    specification ERRORS "a missing next link" {
                      topic "errors"
                      var nextPage = "0"

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        call page()
                      }

                      get page "https://source.test/feed?page=${fromPage}" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                        next nextPage = xpath '/feed/link/@href'
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get("/feed?page=0"), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // six items ask for their documents at once, and the source refuses them all at once: several items fail at the
    // same moment, and the run fails with the failure of an item, never with an error of the engine's own counting
    @Test
    @Timeout(120)
    void thatItemsThatFailAtOnceFailTheRunWithAnItemsFailure() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure(THREADS, "6").configure("data.collector.http.request.retryCount", "1");
            CountDownLatch arrived = new CountDownLatch(6);
            engineCase.source().script(request -> {
                if (!request.path().startsWith("/doc/")) {
                    return Answer.json("""
                            {"items": [{"id": "1"}, {"id": "2"}, {"id": "3"}, {"id": "4"}, {"id": "5"}, {"id": "6"}]}""");
                }
                arrived.countDown();
                try {
                    arrived.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Answer.json(404, NOT_FOUND);
            });
            Ending ending = engineCase.run("""
                    specification ERRORS "items that fail at once" {
                      topic "errors"

                      get list "https://source.test/items" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                      }

                      get doc "https://source.test/doc/${id}" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertTrue(ending.failure() instanceof RuntimeException, ending.causes()::toString);
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("No response received")),
                    ending.causes()::toString);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }
}
