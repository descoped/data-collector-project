package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of how many requests the engine has at the source at once, and where it waits (inventory F20, F21, F22, C11,
 * C13, C16, W8, W9, X22, question 5; the order on one place, question 11, is pinned in PaginationPinsTest). Each item
 * takes one place while everything it calls runs, and a page none; the places are the available processors plus two
 * unless data.collector.worker.threads says otherwise: so the source never has more requests of items at once than
 * there are places. A test holds the documents at the source, waits until the count it pins is reached, and then
 * looks again after a short window to see that no more came; a slow machine can only make the window less able to catch
 * more, never make the test fail.
 */
@ExtendWith(TestServerExtension.class)
class ConcurrencyPinsTest {

    static final String TOPIC = "concurrency";
    static final String JQ_ITEMS = "jq '.items[]'";
    static final String NEXT = "jq '.next'";
    // the next of a page whose body json-items reads alone: null, so the feed ends after the first page
    static final String NO_NEXT = "none";
    static final String PAGE_REQUEST = "GET /items?page=";
    static final String JSON_ITEMS = "json-items";
    static final String DOC = "GET /doc/";
    static final String THREADS = "data.collector.worker.threads";
    static final String ITEMS_PATH = "/items";
    static final int POOL = Runtime.getRuntime().availableProcessors() + 2;

    // a GET of a page, split as the blank says; each item asks for its document, then is stored
    static final String SPECIFICATION = """
            specification concurrency "concurrency" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "concurrency"

              get list "https://source.test/items" {
                items %s key jq '.id' {
                  call doc(id = jq '.id')
                  store item
                }
              }

              get doc(id) "https://source.test/doc/${id}" {
              }
            }
            """;

    // a feed of pages of items that each ask for their document, read ahead as the test's setting says; the first
    // blank is the split, the second the query of the next page
    static final String PAGES = """
            specification concurrency "pages" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "concurrency"
              parameter next = "0"
              parameter none = setting 'none'

              feed loop "https://source.test/items?page=${p}" {
                start p = "${next}"
                items %s key jq '.id' {
                  call doc(id = jq '.id')
                  store item
                }
                next p = %s
              }

              get doc(id) "https://source.test/doc/${id}" {
              }
            }
            """;

    @Inject
    TestServer testServer;

    Set<Path> tempFiles;
    // the script adds to it on the source's threads
    final List<byte[]> served = new CopyOnWriteArrayList<>();

    @BeforeEach
    void snapshot() {
        tempFiles = LeftBehindFiles.snapshot();
    }

    @AfterEach
    void deleteWhatTheRunsLeft() {
        served.forEach(body -> LeftBehindFiles.deleteHolding(tempFiles, body));
    }

    // a case once no request of an earlier test is in flight at the source, so its counts are this test's
    EngineCase quietCase() {
        EngineCase.await(() -> Simulator.scripted().inFlight() == 0, "no request of an earlier test is in flight");
        return EngineCase.of(testServer);
    }

    static String ids(int from, int to) {
        return IntStream.range(from, to).mapToObj(id -> "{\"id\": \"" + id + "\"}").collect(Collectors.joining(", "));
    }

    static List<String> positions(int from, int to) {
        return IntStream.range(from, to).mapToObj(String::valueOf).toList();
    }

    // a page of the items, an object for jq and an array for json-items; every document answers at once
    Answer items(Received request, String items, boolean array) {
        if (!ITEMS_PATH.equals(request.path())) {
            return Answer.json("{}");
        }
        byte[] body = (array ? "[" + items + "]" : "{\"items\": [" + items + "]}").getBytes(StandardCharsets.UTF_8);
        served.add(body);
        return new Answer(200, "application/json", body, Duration.ZERO);
    }

    // pages of two items each, 0 to 19, and an empty page 20; each page names the next
    static Answer pagesOfTwo(Received request) {
        if (!ITEMS_PATH.equals(request.path())) {
            return Answer.json("{}");
        }
        int page = Integer.parseInt(request.query("page"));
        return page < 20
                ? Answer.json("{\"items\": [" + ids(page * 2, page * 2 + 2) + "], \"next\": \"" + (page + 1) + "\"}")
                : Answer.json("{\"items\": []}");
    }

    // a window in which more requests would come if anything let them: the proof that none does is bounded
    static void window() {
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(500));
    }

    static ScriptedSource.Hold holdDocuments(EngineCase engineCase) {
        return engineCase.source().hold(line -> line.startsWith(DOC));
    }

    // F20, inventory 10 of the most dangerous: with the documents held, the source has at most as many requests at
    // once as the pool has threads (processors + 2); fewer items than that have each their one. Once released, every
    // item is asked for once and published in order. This test pins the default pool, so it sets no threads: the
    // count it expects is the processors of the same JVM plus two, three with one CPU
    @ParameterizedTest
    @ValueSource(ints = {5, 50, 500})
    @Timeout(120)
    void thatTheSourceHasAtMostOneRequestForEachThreadOfThePool(int count) throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.source().script(request -> items(request, ids(0, count), false));
            int expected = Math.min(count, POOL);
            ScriptedSource.Hold hold = holdDocuments(engineCase);
            Run run = engineCase.start(SPECIFICATION.formatted(JQ_ITEMS));
            try {
                EngineCase.await(() -> engineCase.source().inFlight() >= expected, "the documents are in flight");
                window();
                assertEquals(expected, engineCase.source().maxInFlight(), "no more than the pool's threads at once");
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(count + 1, engineCase.source().requests().size());
            assertEquals(positions(0, count), engineCase.positions(TOPIC));
        }
    }

    // F20: data.collector.worker.threads sets the pool, and so the most requests at once
    @Test
    @Timeout(60)
    void thatTheConfiguredThreadsAreTheMostRequestsAtOnce() throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "4");
            engineCase.source().script(request -> items(request, ids(0, 20), false));
            ScriptedSource.Hold hold = holdDocuments(engineCase);
            Run run = engineCase.start(SPECIFICATION.formatted(JQ_ITEMS));
            try {
                EngineCase.await(() -> engineCase.source().inFlight() >= 4, "four documents are in flight");
                window();
                assertEquals(4, engineCase.source().maxInFlight());
            } finally {
                hold.release();
            }

            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());
            assertEquals(positions(0, 20), engineCase.positions(TOPIC));
        }
    }

    // C11, C13, F20: pages of two items, their documents held. Read-ahead 1 asks for no page while page 0's two
    // positions are unpublished; read-ahead 6 asks for pages 1 and 2 (each once the page before it is counted, one at
    // a time) and stops at six unpublished positions. Every page is asked for once, in order
    @Test
    @Timeout(60)
    void thatTheReadAheadAsksForPagesUntilItsCountOfUnpublishedPositions() throws Exception {
        for (int readAhead : new int[]{1, 6}) {
            try (EngineCase engineCase = quietCase()) {
                engineCase.source().script(ConcurrencyPinsTest::pagesOfTwo);
                int pages = readAhead == 1 ? 1 : 3;
                // sixteen threads: more than the six held documents and the pages beside them, so only the read-ahead
                // holds the pages back
                engineCase.settings().configure(THREADS, "16").readAhead(readAhead);
                ScriptedSource.Hold hold = holdDocuments(engineCase);
                Run run = engineCase.start(PAGES.formatted(JQ_ITEMS, NEXT));
                List<String> whileHeld;
                try {
                    EngineCase.await(() -> engineCase.source().inFlight() >= pages * 2, "the documents of the pages read ahead are in flight");
                    window();
                    whileHeld = engineCase.source().lines().stream().sorted().toList();
                } finally {
                    hold.release();
                }
                List<String> expected = Stream.concat(positions(0, pages * 2).stream().map(id -> DOC + id),
                        IntStream.range(0, pages).mapToObj(page -> PAGE_REQUEST + page)).sorted().toList();
                assertEquals(expected, whileHeld, "read-ahead " + readAhead);

                assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());
                assertEquals(IntStream.rangeClosed(0, 20).mapToObj(page -> PAGE_REQUEST + page).toList(),
                        engineCase.source().lines().stream().filter(line -> line.startsWith("GET /items")).toList());
                assertEquals(positions(0, 40), engineCase.positions(TOPIC));
            }
        }
    }

    // F20, C16: a large read-ahead is held back by the limit of places alone, which counts items only: eight places,
    // fewer than the forty documents; eight documents are held, and a page request, answered at once, can come beside
    // them
    @Test
    @Timeout(60)
    void thatALargeReadAheadIsHeldBackByTheLimitOfPlacesAlone() throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "8").readAhead(1000);
            engineCase.source().script(ConcurrencyPinsTest::pagesOfTwo);
            ScriptedSource.Hold hold = holdDocuments(engineCase);
            Run run = engineCase.start(PAGES.formatted(JQ_ITEMS, NEXT));
            try {
                EngineCase.await(() -> engineCase.source().inFlight() >= 8, "the places are taken");
                window();
                assertEquals(8, engineCase.source().inFlight(), "eight documents at once");
                assertTrue(engineCase.source().maxInFlight() <= 9, "and at most one page beside them");
            } finally {
                hold.release();
            }

            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());
            assertEquals(positions(0, 40), engineCase.positions(TOPIC));
        }
    }

    // F21, W9, X22: with json-items each item takes one place, and a page none: four places give four requests at
    // once, and two places in a feed two
    @Test
    @Timeout(60)
    void thatJsonItemsTakesOnePlaceForEachItem() throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "4");
            engineCase.source().script(request -> items(request, ids(0, 20), true));
            ScriptedSource.Hold hold = holdDocuments(engineCase);
            Run run = engineCase.start(SPECIFICATION.formatted(JSON_ITEMS));
            try {
                EngineCase.await(() -> engineCase.source().inFlight() >= 2, "two documents are in flight");
                window();
                assertEquals(4, engineCase.source().maxInFlight(), "four places, four items at once");
            } finally {
                hold.release();
            }
            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());
            assertEquals(positions(0, 20), engineCase.positions(TOPIC));
        }
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "2").readAhead(1);
            engineCase.source().script(request -> items(request, ids(0, 20), true));
            ScriptedSource.Hold hold = holdDocuments(engineCase);
            Run run = engineCase.start(PAGES.formatted(JSON_ITEMS, NO_NEXT));
            try {
                EngineCase.await(() -> engineCase.source().inFlight() >= 1, "a document is in flight");
                window();
                assertEquals(2, engineCase.source().maxInFlight(), "two places in a feed, two items at once");
            } finally {
                hold.release();
            }
            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());
            assertEquals(positions(0, 20), engineCase.positions(TOPIC));
        }
    }

    // F21, X22, question 5: with one place in a feed, json-items runs its items one at a time: the page takes
    // no place, so its items have the one place, and the run completes
    @Test
    @Timeout(60)
    void thatJsonItemsWithOnePlaceInAFeedCompletes() throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "1").readAhead(1);
            engineCase.source().script(request -> items(request, ids(0, 2), true));
            Ending ending = engineCase.start(PAGES.formatted(JSON_ITEMS, NO_NEXT)).awaitEnd();

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(PAGE_REQUEST + 0, DOC + 0, DOC + 1), engineCase.source().lines());
            assertEquals(positions(0, 2), engineCase.positions(TOPIC));
            assertEquals(1, engineCase.source().maxInFlight(), "one place, one request at once");
        }
    }

    // F22, W8: json-items waits for every 1000 items before it reads more: with the first item's document held, items
    // 2 to 1000 are asked for and 1001 is not, until the first is answered. Then every item is asked for and published.
    // Eight places: the held item takes one, and the others run beside it
    @Test
    @Timeout(120)
    void thatJsonItemsWaitsForEachThousandItems() throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "8");
            engineCase.source().script(request -> items(request, ids(1, 2501), true));
            ScriptedSource.Hold hold = engineCase.source().hold("GET", "/doc/1");
            Run run = engineCase.start(SPECIFICATION.formatted(JSON_ITEMS));
            try {
                EngineCase.await(() -> engineCase.source().lines().size() >= 1001, "the page and the first thousand documents are asked for");
                window();
                assertEquals(1001, engineCase.source().lines().size());
                assertFalse(engineCase.source().lines().contains("GET /doc/1001"), "item 1001 waits for the first thousand");
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(2501, engineCase.source().lines().size());
            assertEquals(positions(1, 2501), engineCase.positions(TOPIC));
        }
    }

    // W8, E5: a stop while json-items waits for its first thousand items: the held item ends at its next check, and
    // every item after the thousand ends at its start, so no item after it is asked for; the run ends stopped and
    // nothing is published, since the first item, before all others, never stored. Eight places, as above
    @Test
    @Timeout(120)
    void thatAStopWhileJsonItemsWaitsEndsTheItemsAfterIt() throws Exception {
        try (EngineCase engineCase = quietCase()) {
            engineCase.settings().configure(THREADS, "8");
            engineCase.source().script(request -> items(request, ids(1, 2501), true));
            ScriptedSource.Hold hold = engineCase.source().hold("GET", "/doc/1");
            Run run = engineCase.start(SPECIFICATION.formatted(JSON_ITEMS));
            try {
                EngineCase.await(() -> engineCase.source().lines().size() >= 1001, "the page and the first thousand documents are asked for");
                run.stop();
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertTrue(ending.isStopped(), ending.causes()::toString);
            assertEquals(1001, engineCase.source().lines().size(), "no item after the first thousand is asked for");
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }
}
