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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what today's engine does when it pages (group C of the engine inventory, and X3, X10, X11, X30 of its odd
 * behaviours), written as text on EngineCase. Each pins what the engine does, also where that looks wrong; a test of
 * an odd behaviour carries the tag "odd" and names its id.
 *
 * The feed of most tests: page p (0, 1 and 2) has the items 3p+1, 3p+2 and 3p+3 and the next page p+1; page 3 has
 * none. Each item asks for its document, then stores itself.
 */
@ExtendWith(TestServerExtension.class)
class PaginationPinsTest {

    static final String TOPIC = "pagination";
    static final String PAGES_TOPIC = TOPIC + "-pages";
    static final String GET = "GET";
    static final String THREADS = "data.collector.worker.threads";
    static final String ITEMS = "/items";
    static final String PAGE = "page";
    static final String DOC = """
            {"doc": true}""";
    static final String NOT_FOUND = "Not found";
    static final String NONE = "none";
    static final String DOC_1 = "/doc/1";
    static final String DOC_2 = "/doc/2";
    static final String DOC_3 = "/doc/3";
    static final String PAGE_1 = "/items?page=1";
    static final String COMPLETION = "CompletionException";
    static final String NULL_POINTER = "NullPointerException";
    static final String THE_RUN_FAILS = "the run fails";

    // the feed, read ahead as the blank says
    static final String FEED = """
            specification PAGINATION "read-ahead" {
              topic "pagination"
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

    // page p of a feed of the given number of pages with three items each, then an empty page
    static String page(int page, int pages) {
        if (page >= pages) {
            return """
                    {"items": []}""";
        }
        int first = 3 * page + 1;
        return """
                {"items": [{"id": "%d"}, {"id": "%d"}, {"id": "%d"}], "next": "%d"}""".formatted(first, first + 1, first + 2, page + 1);
    }

    static Answer feed(Received request) {
        if (ITEMS.equals(request.path())) {
            return Answer.json(page(Integer.parseInt(request.query(PAGE)), 3));
        }
        return request.path().startsWith("/doc/") ? Answer.json(DOC) : Answer.text(404, NOT_FOUND);
    }

    static List<String> get(String... targets) {
        return Arrays.stream(targets).map(target -> GET + " " + target).toList();
    }

    static String pageTarget(int page) {
        return "/items?page=" + page;
    }

    static boolean requested(EngineCase engineCase, String target) {
        return engineCase.source().lines().contains(GET + " " + target);
    }

    // ---- C11: when the next page is asked for ----

    // every document is held; the test releases them one by one, in order, and waits until each is published. When
    // the source gets a page request, it records the last position published at that moment. The test waits for each
    // page request after the position the expectation names (none: before the first release), so a page asked for
    // later fails the wait, and one asked for earlier is recorded with an earlier position
    Map<Integer, String> readAhead(int readAhead, Map<Integer, String> expected) throws Exception {
        Map<Integer, String> lastPublishedAtRequest = new ConcurrentHashMap<>();
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "12")) {
            engineCase.source().script(request -> {
                if (ITEMS.equals(request.path())) {
                    String last = engineCase.store().lastPosition(TOPIC);
                    lastPublishedAtRequest.put(Integer.parseInt(request.query(PAGE)), last == null ? NONE : last);
                }
                return feed(request);
            });
            List<ScriptedSource.Hold> holds = new ArrayList<>();
            for (int position = 1; position <= 9; position++) {
                holds.add(engineCase.source().hold(GET, "/doc/" + position));
            }
            EngineCase.Run run = engineCase.start(FEED.formatted(readAhead));
            awaitPages(engineCase, expected, NONE);
            for (int position = 1; position <= 9; position++) {
                String published = Integer.toString(position);
                holds.get(position - 1).release();
                EngineCase.await(() -> published.equals(engineCase.store().lastPosition(TOPIC)), published + " is published");
                awaitPages(engineCase, expected, published);
            }
            assertEquals(Status.COMPLETED, run.awaitEnd().status());
            assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"), engineCase.positions(TOPIC));
        }
        return new TreeMap<>(lastPublishedAtRequest);
    }

    // waits for each page the expectation asks for after a position
    static void awaitPages(EngineCase engineCase, Map<Integer, String> expected, String after) {
        expected.forEach((page, at) -> {
            if (at.equals(after)) {
                EngineCase.await(() -> requested(engineCase, pageTarget(page)), "page " + page + " is asked for after " + after);
            }
        });
    }

    // read-ahead 1: the next page once every position of the pages before it is published
    @Test
    @Timeout(120)
    void thatReadAheadOneAsksForTheNextPageWhenEveryPositionIsPublished() throws Exception {
        Map<Integer, String> expected = Map.of(0, NONE, 1, "3", 2, "6", 3, "9");
        assertEquals(expected, readAhead(1, expected));
    }

    // read-ahead 2: once fewer than 2 positions, over all pages asked for, are not published
    @Test
    @Timeout(120)
    void thatReadAheadTwoAsksForTheNextPageWhenOnePositionIsLeft() throws Exception {
        Map<Integer, String> expected = Map.of(0, NONE, 1, "2", 2, "5", 3, "8");
        assertEquals(expected, readAhead(2, expected));
    }

    // read-ahead 4, more than a page: page 1 at once, when page 0's three positions are counted; then each page once
    // fewer than 4 positions are not published
    @Test
    @Timeout(120)
    void thatAReadAheadLargerThanAPageAsksForTheNextPageBeforeAnyPositionIsPublished() throws Exception {
        Map<Integer, String> expected = Map.of(0, NONE, 1, NONE, 2, "3", 3, "6");
        assertEquals(expected, readAhead(4, expected));
    }

    // C12: the page function has an each after its items that asks for a link, held. Page 0's items are published,
    // so read-ahead 10 would ask for page 1, but the next page is chained on the page's steps: it is asked for only
    // once the link is answered. Four threads: the page's thread waits on the link, and its two items need threads of
    // their own to be published meanwhile. The items send no request, and the page's thread sends the rest in order
    @Test
    @Timeout(120)
    void thatTheNextPageIsAskedForOnlyWhenThePageStepsAreDone() throws Exception {
        AtomicBoolean linkReleased = new AtomicBoolean();
        Map<String, Boolean> releasedAtRequest = new ConcurrentHashMap<>();
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "4")) {
            engineCase.source().script(request -> {
                releasedAtRequest.putIfAbsent(request.target(), linkReleased.get());
                return switch (request.target()) {
                    case "/items?page=0" -> Answer.json("""
                            {"items": [{"id": "1"}, {"id": "2"}], "links": [{"name": "a"}], "next": "1"}""");
                    case "/items?page=1" -> Answer.json("""
                            {"items": []}""");
                    default -> Answer.json(DOC);
                };
            });
            ScriptedSource.Hold link = engineCase.source().hold(GET, "/link/a");
            EngineCase.Run run = engineCase.start("""
                    specification PAGINATION "steps after the items" {
                      topic "pagination"
                      var nextPage = "0"

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 10
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        each jq '.links[]' {
                          call link(name = jq '.name')
                        }
                        next nextPage = jq '.next'
                      }

                      get link "https://source.test/link/${name}" {
                      }
                    }
                    """);
            try {
                assertTrue(link.awaitArrived(20, TimeUnit.SECONDS), "the page asks for its link");
                EngineCase.await(() -> "2".equals(engineCase.store().lastPosition(TOPIC)), "the page's items are published");
                linkReleased.set(true);
            } finally {
                link.release();
            }
            assertEquals(Status.COMPLETED, run.awaitEnd().status());

            assertEquals(get(pageTarget(0), "/link/a", PAGE_1), engineCase.source().lines());
            assertEquals(Boolean.TRUE, releasedAtRequest.get(PAGE_1), "page 1 is asked for after the link is answered");
        }
    }

    // C16: on one thread a read-ahead page waits behind the items already queued: every document of page 0 is asked
    // for before page 1. On the engine that runs the model (F20 in docs/new-engine.md), a page takes no place: the
    // documents are asked for one at a time, in order, and each page before its own documents, but a page read ahead
    // can be asked for while the last document of the page before it is
    @Test
    @Timeout(120)
    void thatOnOneThreadAReadAheadPageWaitsBehindTheQueuedItems() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "1")) {
            engineCase.source().script(PaginationPinsTest::feed);
            assertEquals(Status.COMPLETED, engineCase.run(FEED.formatted(10)).status());
            if (EngineCase.onTheModelEngine()) {
                List<String> lines = engineCase.source().lines();
                assertEquals(get(DOC_1, DOC_2, DOC_3, "/doc/4", "/doc/5", "/doc/6", "/doc/7", "/doc/8", "/doc/9"),
                        lines.stream().filter(line -> line.contains("/doc/")).toList());
                assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2), pageTarget(3)),
                        lines.stream().filter(line -> line.contains(ITEMS)).toList());
                for (int page = 0; page < 3; page++) {
                    assertTrue(lines.indexOf(GET + " " + pageTarget(page)) < lines.indexOf(GET + " /doc/" + (3 * page + 1)),
                            lines::toString);
                }
                assertEquals(List.of("0", "1", "2"), engineCase.positions(PAGES_TOPIC));
                return;
            }

            assertEquals(get(pageTarget(0), DOC_1, DOC_2, DOC_3, pageTarget(1), "/doc/4", "/doc/5", "/doc/6",
                    pageTarget(2), "/doc/7", "/doc/8", "/doc/9", pageTarget(3)), engineCase.source().lines());
            assertEquals(List.of("0", "1", "2"), engineCase.positions(PAGES_TOPIC));
        }
    }

    // C17: a paginate gives nothing back to the function that called it: the call after it reads the cursor's
    // variable as the run started, not the last page's next
    @Test
    @Timeout(120)
    void thatAPaginateGivesNothingBackToItsCaller() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.target()) {
                case "/items?page=0" -> Answer.json("""
                        {"items": [{"id": "1"}], "next": "1"}""");
                case "/items?page=1" -> Answer.json("""
                        {"items": []}""");
                default -> Answer.json(DOC);
            });
            Ending ending = engineCase.run("""
                    specification PAGINATION "after a paginate" {
                      topic "pagination"
                      var nextPage = "0"

                      get start "https://source.test/start" {
                        call loop()
                        call after()
                      }

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next nextPage = jq '.next'
                      }

                      get after "https://source.test/after/${nextPage}" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get("/start", pageTarget(0), pageTarget(1), "/after/0"), engineCase.source().lines());
        }
    }

    // ---- C19, C20, X11: a page that does not end in its items ----

    static final String WITHOUT_ITEMS = """
            specification PAGINATION "a page without items" {
              topic "pagination"
              var nextPage = "0"

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                read-ahead 1
                call page()
              }

              get page "https://source.test/items?page=${fromPage}" {
                next nextPage = jq '.next'
              }
            }
            """;

    // C19, X11: a paginate whose page has no items fails after its first page with a NullPointerException. On the
    // engine that runs the model (X11 in docs/new-engine.md), it pages on: page 1 has no next, and the run completes
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAPageWithoutItemsFailsAfterTheFirstPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("0".equals(request.query(PAGE)) ? """
                    {"next": "1"}""" : "{}"));
            Ending ending = engineCase.run(WITHOUT_ITEMS);
            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                assertEquals(get(pageTarget(0), pageTarget(1)), engineCase.source().lines());
                return;
            }

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertTrue(ending.causes().getFirst().startsWith(NULL_POINTER), ending.causes()::toString);
        }
    }

    // C19: unless the until holds after that page: then the run completes
    @Test
    @Timeout(120)
    void thatAPageWithoutItemsWhoseUntilHoldsCompletes() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"last": true}"""));
            assertEquals(Status.COMPLETED, engineCase.run(WITHOUT_ITEMS).status());
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
        }
    }

    // C20, X11: a call after the items replaces the page's record of its items with the called function's: the items
    // are not awaited, and the run fails after page 0 with a NullPointerException while they are in flight. Their
    // documents are held, so none finishes first; the pool waits 5 s for them and interrupts them, so nothing is
    // published. Five threads: the page's and one for each of the three items, so all three ask for their documents
    // while the page's thread sends /other (on fewer, an item queued behind a held one never runs). The items and
    // the page send at once, so the requests are compared sorted. On the engine that runs the model (X11 in
    // docs/new-engine.md), the page waits for its items and the run completes
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatACallAfterTheItemsFailsThePageWhileItsItemsRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "5")) {
            engineCase.source().script(request -> ITEMS.equals(request.path())
                    ? Answer.json(page(Integer.parseInt(request.query(PAGE)), 3))
                    : Answer.json(DOC));
            ScriptedSource.Hold first = engineCase.source().hold(GET, DOC_1);
            ScriptedSource.Hold second = engineCase.source().hold(GET, DOC_2);
            ScriptedSource.Hold third = engineCase.source().hold(GET, DOC_3);
            String text = """
                    specification PAGINATION "a call after the items" {
                      topic "pagination"
                      var nextPage = "0"

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        keep-pages
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                        next nextPage = jq '.next'
                        call other()
                      }

                      get doc "https://source.test/doc/${id}" {
                      }

                      get other "https://source.test/other" {
                      }
                    }
                    """;
            if (EngineCase.onTheModelEngine()) {
                assertAPageWaitsForItsItemsBeforeItsCall(engineCase, text, List.of(first, second, third));
                return;
            }
            Ending ending = engineCase.run(text);
            List.of(first, second, third).forEach(ScriptedSource.Hold::release);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertTrue(ending.causes().getFirst().startsWith(NULL_POINTER), ending.causes()::toString);
            assertEquals(get(DOC_1, DOC_2, DOC_3, pageTarget(0), "/other"), engineCase.source().lines().stream().sorted().toList());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC));
        }
    }

    // X11 on the engine that runs the model: the page's call runs while its items do, and the page waits for its items;
    // the feed's three pages are written in full, and the empty page after them calls nothing
    static void assertAPageWaitsForItsItemsBeforeItsCall(EngineCase engineCase, String text, List<ScriptedSource.Hold> holds)
            throws InterruptedException {
        EngineCase.Run run = engineCase.start(text);
        try {
            EngineCase.await(() -> requested(engineCase, DOC_1) && requested(engineCase, DOC_2) && requested(engineCase, DOC_3)
                    && requested(engineCase, "/other"), "the three items ask for their documents and the page calls other");
        } finally {
            holds.forEach(ScriptedSource.Hold::release);
        }
        Ending ending = run.awaitEnd();
        assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
        assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"), engineCase.positions(TOPIC));
        assertEquals(List.of("0", "1", "2"), engineCase.positions(PAGES_TOPIC));
        assertEquals(3, engineCase.source().lines().stream().filter("GET /other"::equals).count());
    }

    // ---- X3: an item that stores nothing, under a paginate ----

    // item 2 has no parts, so its each stores nothing and its position never completes; 3 and every position after it
    // wait behind it
    static final String STORES_NOTHING = """
            specification PAGINATION "an item that stores nothing" {
              topic "pagination"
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
                  each jq '.parts[]' {
                    store part
                  }
                }
                next nextPage = jq '.next'
              }
            }
            """;

    // X3 on the engine that runs the model: every position that stores is published, every page with items is kept
    static void assertEveryPositionThatStoresIsPublished(EngineCase engineCase, int readAhead) throws InterruptedException {
        assertEquals(Status.COMPLETED, engineCase.run(STORES_NOTHING.formatted(readAhead)).status());
        assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2)), engineCase.source().lines());
        assertEquals(List.of("1", "3", "4", "5", "6"), engineCase.positions(TOPIC));
        assertEquals(List.of("0", "1"), engineCase.positions(PAGES_TOPIC));
    }

    static Answer partsFeed(Received request) {
        return switch (request.target()) {
            case "/items?page=0" -> Answer.json("""
                    {"items": [{"id": "1", "parts": [1]}, {"id": "2", "parts": []}, {"id": "3", "parts": [3]}], "next": "1"}""");
            case "/items?page=1" -> Answer.json("""
                    {"items": [{"id": "4", "parts": [4]}, {"id": "5", "parts": [5]}, {"id": "6", "parts": [6]}], "next": "2"}""");
            case "/items?page=2" -> Answer.json("""
                    {"items": []}""");
            default -> Answer.text(404, NOT_FOUND);
        };
    }

    // X3, question 3, read-ahead 1: page 0 is kept, although 3 is never published; two positions stay unpublished,
    // so page 1 is never asked for, and the paginate waits for ever. A stop does not end the wait (X2); an interrupt
    // of the run's thread does, and the run fails. On the engine that runs the model (X3 in docs/new-engine.md), 2 is
    // no message and holds nothing back
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnItemThatStoresNothingHangsAPaginateThatReadsAheadOne() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::partsFeed);
            if (EngineCase.onTheModelEngine()) {
                assertEveryPositionThatStoresIsPublished(engineCase, 1);
                return;
            }
            EngineCase.Run run = engineCase.start(STORES_NOTHING.formatted(1));
            EngineCase.await(() -> "0".equals(engineCase.store().lastPosition(PAGES_TOPIC)), "page 0 is kept");

            try {
                assertFalse(run.endsWithin(Duration.ofSeconds(3)), "the paginate waits");
                run.stop();
                assertFalse(run.endsWithin(Duration.ofSeconds(3)), "a stop does not end the wait");
            } finally {
                // only an interrupt ends the wait
                run.thread().interrupt();
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.FAILED, ending.status());
            assertEquals(get(pageTarget(0)), engineCase.source().lines(), "page 1 is never asked for");
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
            assertEquals(List.of("0"), engineCase.positions(PAGES_TOPIC));
        }
    }

    // X3, question 3, read-ahead 10: the run completes; every page with items is kept, although only 1 is published
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnItemThatStoresNothingDropsEveryLaterPositionAndKeepsThePagesWhenReadingAheadTen() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::partsFeed);
            if (EngineCase.onTheModelEngine()) {
                assertEveryPositionThatStoresIsPublished(engineCase, 10);
                return;
            }
            assertEquals(Status.COMPLETED, engineCase.run(STORES_NOTHING.formatted(10)).status());

            assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2)), engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.positions(PAGES_TOPIC));
        }
    }

    // ---- C7, C8, X10: what the until sees after a page ----

    static final String UNTIL = """
            specification PAGINATION "until" {
              topic "pagination"
              var nextPage = "0"
              var max = "2"

              paginate loop {
                cursor fromPage = nextPage
                until %s
                read-ahead 1
                call page()
              }

              get page "https://source.test/items?page=${fromPage}" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next nextPage = jq '.next'
              }
            }
            """;

    static Answer onePerPage(Received request) {
        int page = Integer.parseInt(request.query(PAGE));
        return Answer.json("""
                {"items": [{"id": "%d"}], "next": "%d"}""".formatted(page + 1, page + 1));
    }

    // C7, X10: an until that reads a variable of the specification fails the run after page 0: the check after a
    // page sees only the page's next values (the check inside the page sees every variable, and passes)
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnUntilThatReadsAnotherVariableFailsAfterTheFirstPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run(UNTIL.formatted("${nextPage > max}"));

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
            assertEquals(List.of("Variable"), ending.kinds(), ending.causes()::toString);
            assertTrue(ending.causes().getFirst().endsWith("variable 'max' is undefined"), ending.causes()::toString);
        }
    }

    // C8: an until that is not a boolean fails the page with a ClassCastException
    @Test
    @Timeout(120)
    void thatAnUntilThatIsNotABooleanFails() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run(UNTIL.formatted("${nextPage}"));

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertEquals(List.of(COMPLETION, "ClassCastException"), ending.kinds(), ending.causes()::toString);
        }
    }

    // C8: an until that is null fails with a NullPointerException
    @Test
    @Timeout(120)
    void thatAnUntilThatIsNullFails() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run(UNTIL.formatted("${null}"));

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertEquals(List.of(COMPLETION, NULL_POINTER), ending.kinds(), ending.causes()::toString);
        }
    }

    // C7, X10, question 1: the MoveIt shape, 12 pages, until ${nextPage > totalPages} with both as next values. They
    // are text, and two texts compare as text: after page 1, "2" > "12" holds, so the run ends after its first page
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnUntilComparesTwoNextValues() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> {
                int page = Integer.parseInt(request.query(PAGE));
                return Answer.json("""
                        {"items": [{"id": "%d"}], "paging": {"page": %d, "totalPages": 12}}""".formatted(page, page));
            });
            Ending ending = engineCase.run("""
                    specification PAGINATION "moveit" {
                      topic "pagination"
                      var nextPage = "1"

                      paginate loop {
                        cursor fromPage = nextPage
                        until ${nextPage > totalPages}
                        read-ahead 8
                        keep-pages
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next nextPage = jq '.paging.page' as lastPage | ${cast.toLong(lastPage) + 1}
                        next totalPages = jq '.paging.totalPages'
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(PAGE_1), engineCase.source().lines(), "pages 2 to 12 are never asked for");
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
            assertEquals(List.of("1"), engineCase.positions(PAGES_TOPIC));
        }
    }

    // N3a: a page without items ends the stream, but on today's engine the until is evaluated first, on the page's
    // next values: the last page of a feed has no items and no next, and when the cursor's start value is an
    // expression, an until expression that reads the next value finds the null and fails the run. On the engine that
    // runs the model (N3a in docs/new-engine.md), the page without items ends the paging, and the until is not
    // evaluated. Found by the comparison of the engines (EngineComparisonTest), on the resume of a feed whose last
    // page was all that was left, with the start value read from the stream
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnUntilExpressionFailsOnAPageWithoutItems() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": []}"""));
            Ending ending = engineCase.run(UNTIL.formatted("${cast.toLong(nextPage) > 5}")
                    .replace("var nextPage = \"0\"", "var nextPage = ${cast.toLong(\"0\")}"));

            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                return;
            }
            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(COMPLETION, "JexlException", "NullOperand"), ending.kinds(), ending.causes()::toString);
            assertTrue(ending.causes().get(1).endsWith("error caused by null operand"), ending.causes()::toString);
        }
    }

    // C3, question 2: the cursor of the first page is the start value as evaluated, a number; later cursors are the
    // next values, text. The URL adds one to the cursor: 0 + 1 is 1, and "1" + 1 is "11"
    @Test
    @Timeout(120)
    void thatTheCursorIsANumberOnTheFirstPageAndTextAfter() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "1".equals(request.query(PAGE))
                    ? Answer.json("""
                    {"items": [{"id": "1"}], "next": "1"}""")
                    : Answer.json("""
                    {"items": []}"""));
            Ending ending = engineCase.run("""
                    specification PAGINATION "the cursor's type" {
                      topic "pagination"
                      var nextPage = ${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage + 1}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next nextPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(PAGE_1, "/items?page=11"), engineCase.source().lines());
        }
    }

    // C2, X30: a cursor whose variable is not set is the literal text of a reference to it, which no URL can hold:
    // the first page fails before any request
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatACursorOfAnUnsetVariableIsItsReferenceAsText() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run("""
                    specification PAGINATION "an unset cursor" {
                      topic "pagination"

                      paginate loop {
                        cursor fromPage = never
                        until never is null
                        read-ahead 1
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next never = jq '.next'
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(), engineCase.source().lines());
            assertEquals(List.of(COMPLETION, "IllegalArgumentException", "URISyntaxException"), ending.kinds());
            assertTrue(ending.causes().get(1).endsWith("https://source.test/items?page=${never}"), ending.causes()::toString);
        }
    }

    // C21, H2c: the arguments of a paginate's page call are read from the response of the function that called the
    // paginate on its first page, and from the response of the page before on each later page
    @Test
    @Timeout(120)
    void thatThePageCallReadsItsArgumentsFromTheResponseBeforeIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/start" -> Answer.json("""
                        {"y": "from-start"}""");
                case ITEMS -> Answer.json("0".equals(request.query(PAGE)) ? """
                        {"items": [{"id": "1"}], "y": "from-page-0", "next": "1"}""" : """
                        {"items": []}""");
                default -> Answer.text(404, NOT_FOUND);
            });
            Ending ending = engineCase.run("""
                    specification PAGINATION "page arguments" {
                      topic "pagination"
                      var nextPage = "0"

                      get start "https://source.test/start" {
                        call loop()
                      }

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        call page(x = jq '.y')
                      }

                      get page "https://source.test/items?page=${fromPage}&x=${x}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next nextPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get("/start", "/items?page=0&x=from-start", "/items?page=1&x=from-page-0"), engineCase.source().lines());
        }
    }

    // H2c: a paginate that is the start function has no response before its first page: the argument is not set,
    // and the URL that reads it fails as on any variable that is not defined (not as on a null)
    @Test
    @Timeout(120)
    void thatAPageCallArgumentWithoutAResponseIsNotSet() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run("""
                    specification PAGINATION "no response for the argument" {
                      topic "pagination"
                      var nextPage = "0"

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        call page(x = jq '.y')
                      }

                      get page "https://source.test/items?page=${fromPage}&x=${x}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next nextPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status(), THE_RUN_FAILS);
            assertEquals(List.of(), engineCase.source().lines());
            assertEquals(List.of(COMPLETION, "Variable"), ending.kinds(), ending.causes()::toString);
            assertTrue(ending.causes().get(1).endsWith("variable 'x' is undefined"), ending.causes()::toString);
        }
    }
}
