package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what the engine does when it pages (group C of the engine inventory, and X3 and X11 of its odd
 * behaviours), written as text on EngineCase. Each pins what the engine does, also where that looks wrong; a test of
 * an odd behaviour carries the tag "odd" and names its id.
 *
 * The feed of most tests: page p (0, 1 and 2) has the items 3p+1, 3p+2 and 3p+3 and the next page p+1; page 3 has
 * none. Each item asks for its document, then stores itself.
 */
@ExtendWith(TestServerExtension.class)
class PaginationPinsTest {

    static final String TOPIC = "pagination";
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
    static final String THE_RUN_FAILS = "the run fails";

    // the feed, read ahead as the test's setting says
    static final String FEED = """
            specification PAGINATION "read-ahead" {
              uses api 1, jq 1
              topic "pagination"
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
            engineCase.settings().readAhead(readAhead);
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
            Run run = engineCase.start(FEED);
            awaitPages(engineCase, expected, NONE);
            for (int position = 1; position <= 9; position++) {
                String published = Integer.toString(position);
                holds.get(position - 1).release();
                EngineCase.await(() -> published.equals(engineCase.store().lastPosition(TOPIC)), published + " is published");
                awaitPages(engineCase, expected, published);
            }
            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());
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
            engineCase.settings().readAhead(10);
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
            Run run = engineCase.start("""
                    specification PAGINATION "steps after the items" {
                      uses api 1, jq 1
                      topic "pagination"
                      parameter nextPage = "0"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        each jq '.links[]' {
                          call link(name = jq '.name')
                        }
                        next fromPage = jq '.next'
                      }

                      get link(name) "https://source.test/link/${name}" {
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
            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());

            assertEquals(get(pageTarget(0), "/link/a", PAGE_1), engineCase.source().lines());
            assertEquals(Boolean.TRUE, releasedAtRequest.get(PAGE_1), "page 1 is asked for after the link is answered");
        }
    }

    // C16, F20: on one thread the documents are asked for one at a time, in order, and each page before its own
    // documents; a page takes no place, so a page read ahead can be asked for while the last document of the page
    // before it is
    @Test
    @Timeout(120)
    void thatOnOneThreadTheDocumentsAreAskedForInOrderAndEachPageBeforeItsDocuments() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "1")) {
            engineCase.source().script(PaginationPinsTest::feed);
            engineCase.settings().readAhead(10);
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(FEED).status());
            List<String> lines = engineCase.source().lines();
            assertEquals(get(DOC_1, DOC_2, DOC_3, "/doc/4", "/doc/5", "/doc/6", "/doc/7", "/doc/8", "/doc/9"),
                    lines.stream().filter(line -> line.contains("/doc/")).toList());
            assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2), pageTarget(3)),
                    lines.stream().filter(line -> line.contains(ITEMS)).toList());
            for (int page = 0; page < 3; page++) {
                assertTrue(lines.indexOf(GET + " " + pageTarget(page)) < lines.indexOf(GET + " /doc/" + (3 * page + 1)),
                        lines::toString);
            }
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }

    // C17: a feed gives nothing back to the function that called it: the call after it reads the variable its start
    // read as the run started, not the last page's next
    @Test
    @Timeout(120)
    void thatAFeedGivesNothingBackToItsCaller() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.target()) {
                case "/items?page=0" -> Answer.json("""
                        {"items": [{"id": "1"}], "next": "1"}""");
                case "/items?page=1" -> Answer.json("""
                        {"items": []}""");
                default -> Answer.json(DOC);
            });
            Ending ending = engineCase.run("""
                    specification PAGINATION "after a feed" {
                      uses api 1, jq 1
                      topic "pagination"
                      parameter nextPage = "0"

                      get start "https://source.test/start" {
                        call loop()
                        call after()
                      }

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }

                      get after "https://source.test/after/${nextPage}" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get("/start", pageTarget(0), pageTarget(1), "/after/0"), engineCase.source().lines());
        }
    }

    // ---- C19, C20, X11: a page that does not end in its items ----

    static final String WITHOUT_ITEMS = """
            specification PAGINATION "a page without items" {
              uses api 1, jq 1
              topic "pagination"
              parameter nextPage = "0"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = "${nextPage}"
                next fromPage = jq '.next'
              }
            }
            """;

    // C19, X11: a feed without an items step pages on: page 1 has no next, and the run completes
    @Test
    @Timeout(120)
    void thatAFeedWithoutItemsPagesOn() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("0".equals(request.query(PAGE)) ? """
                    {"next": "1"}""" : "{}"));
            Ending ending = engineCase.run(WITHOUT_ITEMS);
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(get(pageTarget(0), pageTarget(1)), engineCase.source().lines());
        }
    }

    // C19: unless its stop holds after that page: then the run completes
    @Test
    @Timeout(120)
    void thatAFeedWithoutItemsWhoseStopHoldsCompletes() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"last": true, "next": "1"}"""));
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(WITHOUT_ITEMS.replace("next fromPage = jq '.next'",
                    "next fromPage = jq '.next'\n    stop when jq '.last' = true")).status());
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
        }
    }

    // C20, X11: a call after the items runs while the items do, and the page waits for its items: their documents
    // are held until all three items have asked for theirs and the page has called other, and the run completes.
    // Five places, so all three items ask for their documents at once
    @Test
    @Timeout(120)
    void thatACallAfterTheItemsRunsWhileThePageWaitsForItsItems() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "5")) {
            engineCase.source().script(request -> ITEMS.equals(request.path())
                    ? Answer.json(page(Integer.parseInt(request.query(PAGE)), 3))
                    : Answer.json(DOC));
            ScriptedSource.Hold first = engineCase.source().hold(GET, DOC_1);
            ScriptedSource.Hold second = engineCase.source().hold(GET, DOC_2);
            ScriptedSource.Hold third = engineCase.source().hold(GET, DOC_3);
            String text = """
                    specification PAGINATION "a call after the items" {
                      uses api 1, jq 1
                      topic "pagination"
                      parameter nextPage = "0"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                        call other()
                        next fromPage = jq '.next'
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }

                      get other "https://source.test/other" {
                      }
                    }
                    """;
            // the feed's three pages are written in full, and the empty page after them calls nothing
            Run run = engineCase.start(text);
            try {
                EngineCase.await(() -> requested(engineCase, DOC_1) && requested(engineCase, DOC_2) && requested(engineCase, DOC_3)
                        && requested(engineCase, "/other"), "the three items ask for their documents and the page calls other");
            } finally {
                List.of(first, second, third).forEach(ScriptedSource.Hold::release);
            }
            Ending ending = run.awaitEnd();
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
            assertEquals(3, engineCase.source().lines().stream().filter("GET /other"::equals).count());
        }
    }

    // ---- X3: an item that stores nothing, in a feed ----

    // item 2 has no parts, so its each stores nothing: it is no message, and holds nothing back
    static final String STORES_NOTHING = """
            specification PAGINATION "an item that stores nothing" {
              uses api 1, jq 1
              topic "pagination"
              parameter nextPage = "0"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = "${nextPage}"
                items jq '.items[]' key jq '.id' {
                  each jq '.parts[]' {
                    store part
                  }
                }
                next fromPage = jq '.next'
              }
            }
            """;

    // X3: every position that stores is published, every page with items is kept
    static void assertEveryPositionThatStoresIsPublished(EngineCase engineCase, int readAhead) throws InterruptedException {
        engineCase.settings().readAhead(readAhead);
        assertEquals(WorkerStatus.COMPLETED, engineCase.run(STORES_NOTHING).status());
        assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2)), engineCase.source().lines());
        assertEquals(List.of("1", "3", "4", "5", "6"), engineCase.positions(TOPIC));
        assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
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

    // X2, X3, read-ahead 1: item 2 holds nothing back, so the feed asks for page 1 and completes
    @Test
    @Timeout(120)
    void thatAnItemThatStoresNothingHoldsNothingBackWhenReadingAheadOne() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::partsFeed);
            assertEveryPositionThatStoresIsPublished(engineCase, 1);
        }
    }

    // X3, read-ahead 10
    @Test
    @Timeout(120)
    void thatAnItemThatStoresNothingHoldsNothingBackWhenReadingAheadTen() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::partsFeed);
            assertEveryPositionThatStoresIsPublished(engineCase, 10);
        }
    }

    // ---- C7, C8, X10: what the stop compares after a page ----

    // the feed of one item a page, whose stop is the blank
    static final String STOP = """
            specification PAGINATION "stop" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "pagination"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next fromPage = jq '.next'
                stop when %s
              }
            }
            """;

    static Answer onePerPage(Received request) {
        int page = Integer.parseInt(request.query(PAGE));
        return Answer.json("""
                {"items": [{"id": "%d"}], "next": "%d", "page": %d, "last": %b}""".formatted(page + 1, page + 1, page, page == 2));
    }

    // the one diagnostic a text is refused with when its worker is built; nothing is asked
    static Diagnostic refused(EngineCase engineCase, String text) {
        PlanException refused = assertThrows(PlanException.class, () -> engineCase.build(text));
        assertEquals(1, refused.diagnostics().size(), refused::getMessage);
        assertEquals(List.of(), engineCase.source().lines());
        return refused.diagnostics().getFirst();
    }

    // C7, X10, N5a: a stop that reads a variable no page has is refused before the run, at the stop
    @Test
    @Timeout(120)
    void thatAStopThatReadsAVariableNoPageHasIsRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Diagnostic diagnostic = refused(engineCase, STOP.formatted("max = true"));

            assertEquals("variable.unset", diagnostic.code());
            assertEquals("loop:stop:left", diagnostic.address().toString());
            assertNull(diagnostic.field());
            assertTrue(diagnostic.message().contains("max"), diagnostic::message);
        }
    }

    // a stop holds after the page whose values it compares: = on a boolean of the page ends the feed at page 2
    @Test
    @Timeout(120)
    void thatAStopEndsTheFeedAtThePageItHoldsOn() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run(STOP.formatted("jq '.last' = true"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2)), engineCase.source().lines());
            assertEquals(List.of("1", "2", "3"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }

    // C8: <, <=, > and >= order numbers only: a stop that orders a value that is not a number (a boolean, a text that
    // does not read as a number) fails the page, with a message that names the feed and the side, never the value
    @ParameterizedTest
    @ValueSource(strings = {"jq '.page' > true", "jq '.page' > jq '.word'", "jq '.word' <= jq '.word'"})
    @Timeout(120)
    void thatAStopThatOrdersAValueThatIsNotANumberFails(String stop) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": [{"id": "1"}], "next": "1", "page": 0, "word": "secret-word"}"""));
            Ending ending = engineCase.run(STOP.formatted(stop));

            assertEquals(WorkerStatus.FAILED, ending.status(), THE_RUN_FAILS);
            String causes = ending.causes().toString();
            String side = stop.startsWith("jq '.word'") ? "two values that are not numbers" : "a right value";
            assertTrue(causes.contains("The stop of the feed 'loop' orders " + side), causes);
            assertTrue(causes.contains("compares numbers only"), causes);
            assertTrue(!causes.contains("secret-word") && !causes.contains("true"), causes);
            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertEquals(List.of(), engineCase.pages(TOPIC), "the failed page is not kept");
        }
    }

    // = and != compare two numbers as numbers, also a text that reads as one: the text "2" of jq equals the number 2,
    // and the page that holds it ends the feed
    @Test
    @Timeout(120)
    void thatAStopComparesATextThatReadsAsANumberAsANumber() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> {
                int page = Integer.parseInt(request.query(PAGE));
                return Answer.json("""
                        {"items": [{"id": "%d"}], "next": "%d", "page": "%d.0"}""".formatted(page + 1, page + 1, page));
            });
            Ending ending = engineCase.run(STOP.formatted("jq '.page' = 2"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(get(pageTarget(0), pageTarget(1), pageTarget(2)), engineCase.source().lines());
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }

    // C7, X10, question 1: the MoveIt shape, stop when jq '.paging.page' >= jq '.paging.totalPages', both numbers of
    // jq. Two numbers compare as numbers: with 9 pages and with 10 the run asks for every page and no more. As texts,
    // "10" >= "9" would not hold and "2" >= "10" would
    @ParameterizedTest
    @ValueSource(ints = {9, 10})
    @Timeout(120)
    void thatAStopComparesTwoNumbersAsNumbers(int totalPages) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> {
                int page = Integer.parseInt(request.query(PAGE));
                return Answer.json("""
                        {"items": [{"id": "%d"}], "paging": {"page": %d, "totalPages": %d}}"""
                        .formatted(page, page, totalPages));
            });
            Ending ending = engineCase.run("""
                    specification PAGINATION "moveit" {
                      uses api 1, jq 1
                      topic "pagination"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = 1
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.paging.page' + 1
                        stop when jq '.paging.page' >= jq '.paging.totalPages'
                      }
                    }
                    """);

            List<String> pages = IntStream.rangeClosed(1, totalPages).mapToObj(Integer::toString).toList();
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(get(pages.stream().map(page -> "/items?page=" + page).toArray(String[]::new)),
                    engineCase.source().lines());
            assertEquals(pages, engineCase.positions(TOPIC));
            assertEquals(pages, engineCase.pages(TOPIC));
        }
    }

    // XPath gives text: its "2" and "10" are read as the numbers they are, so with 2 pages and with 10 the run asks for
    // every page and no more. As texts, "2" >= "10" would hold at the first page, and "10" >= "2" would not hold at
    // the last
    @ParameterizedTest
    @ValueSource(ints = {2, 10})
    @Timeout(120)
    void thatAnXPathStopComparesTextsThatReadAsNumbersAsNumbers(int totalPages) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> {
                int page = Integer.parseInt(request.query(PAGE));
                return Answer.xml("""
                        <page><item><id>%d</id></item><number>%d</number><total>%d</total></page>"""
                        .formatted(page, page, totalPages));
            });
            Ending ending = engineCase.run("""
                    specification PAGINATION "xpath" {
                      uses api 1, xpath 1
                      topic "pagination"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = 1
                        items xpath '/page/item' key xpath '/item/id' {
                          store item
                        }
                        next fromPage = xpath '/page/number' + 1
                        stop when xpath '/page/number' >= xpath '/page/total'
                      }
                    }
                    """);

            List<String> pages = IntStream.rangeClosed(1, totalPages).mapToObj(Integer::toString).toList();
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(get(pages.stream().map(page -> "/items?page=" + page).toArray(String[]::new)),
                    engineCase.source().lines());
            assertEquals(pages, engineCase.positions(TOPIC));
        }
    }

    // N3a: a page without items ends the feed, and its stop is not asked: the last page of a feed has no items and no
    // fields, and a stop that orders a field of it would find null, which orders nothing
    @Test
    @Timeout(120)
    void thatAPageWithoutItemsEndsTheFeedBeforeItsStopIsAsked() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": []}"""));
            Ending ending = engineCase.run(STOP.formatted("jq '.page' > 5"));

            assertEquals(get(pageTarget(0)), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        }
    }

    // a feed whose URL does not read its paging value would ask for the same page again and again: it is refused
    // before the run, at the feed's URL
    @Test
    @Timeout(120)
    void thatAFeedWhoseUrlDoesNotReadItsPagingValueIsRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Diagnostic diagnostic = refused(engineCase, STOP.formatted("jq '.last' = true")
                    .replace("items?page=${fromPage}", "items"));

            assertEquals("variable.paging-unread", diagnostic.code());
            assertEquals("loop", diagnostic.address().toString());
            assertEquals("url", diagnostic.field());
        }
    }

    // a start of null asks for no page: the feed has nothing to start from
    @Test
    @Timeout(120)
    void thatAStartOfNullAsksForNoPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(PaginationPinsTest::onePerPage);
            Ending ending = engineCase.run(STOP.formatted("jq '.last' = true").replace("start fromPage = 0",
                    "start fromPage = setting 'none'"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // C3, question 2: the paging value is a number on every page: on the first page the start value, on the next the
    // next value, a number read by jq that the next adds one to: 1 + 1 is 2; the page mark keeps both as numbers
    @Test
    @Timeout(120)
    void thatThePagingValueIsANumberOnEveryPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("1".equals(request.query(PAGE))
                    ? """
                    {"items": [{"id": "1"}], "next": 1}"""
                    : """
                    {"items": []}"""));
            Ending ending = engineCase.run("""
                    specification PAGINATION "the paging value's type" {
                      uses api 1, jq 1
                      topic "pagination"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = 1
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next' + 1
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get(PAGE_1, "/items?page=2"), engineCase.source().lines());
            assertEquals(List.of("{\"feed\":\"loop\",\"values\":\"e3b0c44298fc1c14\",\"page\":1,\"next\":2}"),
                    engineCase.positions(TOPIC + "-pages"), "the page with items, under its paging value 1");
        }
    }

    // C2, X30, N5a: a start that reads a variable no path to the feed sets is refused before the run, at the start
    @Test
    @Timeout(120)
    void thatAStartOfAnUnsetVariableIsRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Diagnostic diagnostic = refused(engineCase, """
                    specification PAGINATION "an unset start" {
                      uses api 1, jq 1
                      topic "pagination"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${never}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);

            assertEquals("variable.unset", diagnostic.code());
            assertEquals("loop:start", diagnostic.address().toString());
            assertEquals("value", diagnostic.field());
            assertTrue(diagnostic.message().contains("never"), diagnostic::message);
        }
    }

    // C21, H2c: the variables of a feed are the arguments of the call of it, read from the response of the function
    // that called it, the same on every page; only the paging value changes from page to page
    @Test
    @Timeout(120)
    void thatAFeedsArgumentsAreTheSameOnEveryPage() throws Exception {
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
                    specification PAGINATION "feed arguments" {
                      uses api 1, jq 1
                      topic "pagination"
                      parameter nextPage = "0"

                      get start "https://source.test/start" {
                        call loop(x = jq '.y')
                      }

                      feed loop(x) "https://source.test/items?page=${fromPage}&x=${x}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get("/start", "/items?page=0&x=from-start", "/items?page=1&x=from-start"), engineCase.source().lines());
        }
    }

    // H2c, N5a: a feed that is the start function has no caller to give it the variable its URL reads, so the URL is
    // refused before the run
    @Test
    @Timeout(120)
    void thatAFeedVariableNothingSetsIsRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Diagnostic diagnostic = refused(engineCase, """
                    specification PAGINATION "no response for the argument" {
                      uses api 1, jq 1
                      topic "pagination"
                      parameter nextPage = "0"

                      feed loop "https://source.test/items?page=${fromPage}&x=${x}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);

            assertEquals("variable.unset", diagnostic.code());
            assertEquals("loop", diagnostic.address().toString());
            assertEquals("url", diagnostic.field());
            assertTrue(diagnostic.message().contains("The variable x "), diagnostic::message);
        }
    }
}
