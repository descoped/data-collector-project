package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what the engine does on an error (group D of the engine inventory, and I3), written as text on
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
    static final String FEED = """
            specification ERRORS "errors" {
              uses api 1, jq 1
              topic "errors"
              parameter nextPage = "0"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = "${nextPage}"
                items jq '.items[]' key jq '.id' {
                  call doc(id = jq '.id')
                  store item
                }
                next fromPage = jq '.next'
              }

              get doc(id) "https://source.test/doc/${id}" {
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

    // waits until the held request has arrived, at most 20 s; an interrupt is kept for the caller
    static void awaitQuietly(ScriptedSource.Hold hold) {
        try {
            hold.awaitArrived(20, TimeUnit.SECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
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

    // D8: 1001's document is held while 1002 is refused three times; the failure of 1002 cancels 1001's request in
    // flight: the run ends while the source still holds it, and nothing is published. Four places: the three items at
    // once, so 1003 can run while 1001 is held
    @Test
    @Timeout(120)
    void thatAFailedItemCancelsTheRequestOfAnItemBeforeIt() throws Exception {
        try (EngineCase engineCase = feedCase(PAGES, 4)) {
            ScriptedSource.Hold first = engineCase.source().hold(GET, DOC_1001);
            Run run = engineCase.start(FEED.formatted(1));
            assertAFailureCancelsTheRequestsInFlight(engineCase, run, first);
        }
    }

    // the run ends while 1001 is held, and in a window after the end (bounded, as ConcurrencyPinsTest's) the source
    // gets no request
    static void assertNothingIsSentAfterAFailure(EngineCase engineCase, Run run, ScriptedSource.Hold first,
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
        assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
        assertEquals(3, count(engineCase, DOC_1002));
        assertEquals(List.of(), engineCase.positions(TOPIC), "nothing is published");
        assertEquals(List.of(), engineCase.pages(TOPIC));
    }

    // 1002 is refused three times while 1001 is held, and the run ends without the release; 1003 may have asked for its
    // document before the failure, once at most
    static void assertAFailureCancelsTheRequestsInFlight(EngineCase engineCase, Run run, ScriptedSource.Hold first)
            throws InterruptedException {
        Ending ending;
        try {
            assertTrue(first.awaitArrived(20, TimeUnit.SECONDS), "1001 asks for its document");
            ending = run.awaitEnd();
        } finally {
            first.release();
        }
        assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
        assertEquals(List.of(), engineCase.positions(TOPIC), "nothing is published");
        assertEquals(List.of(), engineCase.pages(TOPIC), "the failed page is not kept");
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
            Ending ending = engineCase.run(FEED.formatted(1));

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(PAGE_0, DOC_1001, DOC_1002, DOC_1002, DOC_1002), engineCase.source().lines(),
                    "1003, 1004 and 1005 ask for nothing");
            assertEquals(List.of(FIRST), engineCase.positions(TOPIC));
        }
    }

    // D9, X23: two places, read-ahead 10: one place holds 1001 while the other runs 1002, which fails; the failure
    // cancels everything at once: the run ends while 1001 is held, nothing is published, and the source gets no
    // request after the end
    @Test
    @Timeout(120)
    void thatAFailureCancelsEverythingAtOnceAndNothingIsSentAfterIt() throws Exception {
        try (EngineCase engineCase = feedCase(PAGES, 2)) {
            ScriptedSource.Hold first = engineCase.source().hold(GET, DOC_1001);
            ScriptedSource.Hold readAhead = engineCase.source().hold(GET, DOC_2001);
            // 1002 is refused only once 1001 is held: with two places, the read-ahead page may take the other one
            // first, and 1002 could then fail the run before 1001 ever asked
            engineCase.source().script(request -> {
                if (DOC_1002.equals(request.path())) {
                    awaitQuietly(first);
                }
                return feed(request, PAGES);
            });
            Run run = engineCase.start(FEED.formatted(10));
            assertNothingIsSentAfterAFailure(engineCase, run, first, readAhead);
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
                      uses api 1, jq 1
                      topic "errors"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          each jq '.parts[]' {
                            call part(name = jq '.name')
                          }
                        }
                      }

                      get part(name) "https://source.test/part/${name}" {
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get("/list", "/part/a", PART_B, PART_B, PART_B), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // D14, X29: a filled URL that is not a URI (a space) fails the step before any request, without retries; the
    // failure gives the reason and the place, not the URL, which may hold a secret, and not the JDK's exception, which
    // quotes it
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnInvalidUrlFailsAtOnceWithoutARequest() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "an invalid URL" {
                      uses api 1
                      topic "errors"
                      parameter q = "a b"

                      get search "https://source.test/search?q=${q}" {
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(), engineCase.source().lines(), "no request");
            assertEquals(List.of("IllegalArgumentException"), ending.kinds(), ending.causes()::toString);
            assertFalse(ending.causes().toString().contains("q=a b"), ending.causes()::toString);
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
                      uses api 1, xpath 1
                      topic "errors"

                      get missing "https://source.test/missing" {
                        accept 200
                        accept 404 when xpath '/error/code' is "gone"
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(MISSING, MISSING, MISSING), engineCase.source().lines(), "three attempts");
            assertEquals(List.of("IllegalStateException", "QueryException"), ending.kinds(),
                    "the last attempt's parse error is the cause, without the parser's: " + ending.causes());
            assertEquals("QueryException: Error parsing 0 bytes: SAXParseException at line 1, column 1",
                    ending.causes().get(1));
        }
    }

    // a call that passes token by its name, after the lines the blank gives
    static final String PASSES_TOKEN = """
            specification ERRORS "a name passed on" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "errors"

              get start "https://source.test/start" {
                %s
                call next-one(token)
              }

              get next-one(token) "https://source.test/next" {
              }
            }
            """;

    // D18, N5a: a call that passes a name its step does not see refuses the worker, at the argument; before, a
    // require of the name failed when the run came to it. Nothing is asked
    @Test
    @Timeout(120)
    void thatACallThatPassesAMissingNameIsRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            String text = PASSES_TOKEN.formatted("");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.build(text));

            assertEquals(1, refused.diagnostics().size(), refused::getMessage);
            Diagnostic diagnostic = refused.diagnostics().getFirst();
            assertEquals("variable.unset", diagnostic.code());
            assertEquals("start#0:arguments[token]", diagnostic.address().toString());
            assertNull(diagnostic.field());
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // D18: after a process step, whose names the check cannot know, a call that passes a name the processor did not
    // set fails before it runs
    @Test
    @Timeout(120)
    void thatACallThatPassesANameAProcessorDidNotSetFails() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            engineCase.settings().processor(TestProcessors.Registered.class);
            Ending ending = engineCase.run(PASSES_TOKEN.formatted("process \""
                    + TestProcessors.Registered.class.getName() + "\""));

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(START), engineCase.source().lines());
            assertEquals("QueryException: The value token is not set", ending.causes().getLast(),
                    ending.causes()::toString);
        }
    }

    // D18: an argument that is null is given: the called function runs (its URL does not read the parameter) and the
    // run completes
    @Test
    @Timeout(120)
    void thatAnArgumentThatIsNullIsGiven() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "a null argument" {
                      uses api 1, jq 1
                      topic "errors"

                      get start "https://source.test/start" {
                        call next-one(token = jq '.token')
                      }

                      get next-one(token) "https://source.test/next" {
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status(), "the token is null, and given");
            assertEquals(get(START, "/next"), engineCase.source().lines());
        }
    }

    // D19, X26: an each split with XPath walks the XPath nodes: the part is asked for
    @Test
    @Timeout(120)
    void thatAnEachSplitWithXPathWalksItsNodes() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "/feed".equals(request.path())
                    ? Answer.xml("<feed><entry><id>1</id><part>a</part></entry></feed>")
                    : Answer.json(DOC));
            Ending ending = engineCase.run("""
                    specification ERRORS "each with xpath" {
                      uses api 1, xpath 1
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

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(get("/feed", "/part"), engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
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
                      uses api 1, jq 1
                      topic "errors"

                      get list "https://source.test/list" {
                        items jq '.[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(List.of("QueryException: A jq query reads a JSON object at the top of a document: 26 bytes, application/json is array"), ending.causes());
        }
    }

    // D21, X28: an XPath next that finds nothing fails the page, where jq would give null and end the feed. The
    // next is evaluated before the items fan out, so nothing is published
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnXPathNextThatFindsNothingFailsThePage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.xml("<feed><entry><id>1</id></entry></feed>"));
            Ending ending = engineCase.run("""
                    specification ERRORS "a missing next link" {
                      uses api 1, xpath 1
                      topic "errors"
                      parameter nextPage = "0"

                      feed loop "https://source.test/feed?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                        next fromPage = xpath '/feed/link/@href'
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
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
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                }
                return Answer.json(404, NOT_FOUND);
            });
            Ending ending = engineCase.run("""
                    specification ERRORS "items that fail at once" {
                      uses api 1, jq 1
                      topic "errors"

                      get list "https://source.test/items" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), THE_RUN_FAILS);
            assertTrue(ending.failure() instanceof RuntimeException, ending.causes()::toString);
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("No response received")),
                    ending.causes()::toString);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }
}
