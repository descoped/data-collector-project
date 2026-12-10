package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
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
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * How the entries of a page fan out, on the engine as it is (once ParallelHandlerTest): a page waits at each
 * threshold of data.collector.parallel.queueBuffer.threshold (J2), an entry that fails fails the run in a feed
 * and outside one (D6), and the entry limit is counted by each run on its own (E14). Each test is the text of a
 * specification (EngineCase) against a source it scripts: a feed of entries 1 to 100 in pages of five, in XML.
 */
@ExtendWith(TestServerExtension.class)
class ItemsFanOutTest {

    static final String TOPIC = "fan-out";
    static final String GET = "GET";
    static final String FIRST_PAGE = "GET /events?position=1";
    static final String DOES_NOT_EXIST = "GET /does-not-exist";
    static final List<String> ONE_TO_FIVE = List.of("1", "2", "3", "4", "5");

    @Inject
    TestServer testServer;

    // the page of the feed from a position: five entries, and a link to the next page while there is one
    static String page(int from) {
        int to = Math.min(from + 4, 100);
        String next = to < 100 ? "<link rel=\"next\" href=\"https://source.test/events?position=" + (to + 1) + "\"/>" : "";
        return IntStream.rangeClosed(from, to)
                .mapToObj(id -> "<entry><id>" + id + "</id></entry>")
                .collect(Collectors.joining("", "<feed>" + next, "</feed>"));
    }

    // the feed, a document for each entry, and nothing else (404)
    static Answer feed(Received request) {
        if ("/events".equals(request.path())) {
            return Answer.xml(page(Integer.parseInt(request.query("position"))));
        }
        return request.path().startsWith("/doc/") ? Answer.xml("<doc/>") : Answer.text(404, "not found");
    }

    EngineCase feedCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(ItemsFanOutTest::feed);
        return engineCase;
    }

    static boolean requested(EngineCase engineCase, String target) {
        return engineCase.source().lines().contains(GET + " " + target);
    }

    // whether a state comes within a time; used where a test shows that something does not happen
    static boolean comesWithin(BooleanSupplier condition, long millis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        return condition.getAsBoolean();
    }

    // one page of five entries, each asking for its document. With a threshold of 2 the page fans out two entries and
    // waits for them before the next two: while the source holds the document of 1, nothing asks for the document of
    // 3 (watched for a second), though 2 has asked for its own
    @Test
    @Timeout(120)
    void thatBufferedFanOutWaitsAtEachThreshold() throws Exception {
        try (EngineCase engineCase = feedCase()) {
            engineCase.settings().configure("data.collector.parallel.queueBuffer.threshold", "2");
            ScriptedSource.Hold hold = engineCase.source().hold(GET, "/doc/1");
            Run run = engineCase.start("""
                    specification FAN-OUT "a page" {
                      uses api 1, xpath 1
                      topic "fan-out"
                      source "https://source.test" {
                        header accept = "application/xml"
                      }

                      get page "https://source.test/events?position=1" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          call doc(id = xpath '/entry/id')
                          store entry
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }
                    }
                    """);
            try {
                assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "1 asks for its document");
                EngineCase.await(() -> requested(engineCase, "/doc/2"), "2 asks for its document");
                assertFalse(comesWithin(() -> requested(engineCase, "/doc/3"), 1000), "3 waits for 1 and 2");
            } finally {
                hold.release();
            }
            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());

            List<String> requests = engineCase.source().lines();
            assertEquals(FIRST_PAGE, requests.getFirst());
            assertEquals(List.of("GET /doc/1", "GET /doc/2", "GET /doc/3", "GET /doc/4", "GET /doc/5", FIRST_PAGE),
                    requests.stream().sorted().toList());
            assertEquals(ONE_TO_FIVE, engineCase.positions(TOPIC));
        }
    }

    // each entry of the page asks for a target the source does not have (404, three attempts): the page fails, and
    // with it the run. The blank: the page, one get or a feed
    static final String FAILING_ENTRIES = """
            specification FAN-OUT "failing entries" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "fan-out"
              source "https://source.test" {
                header accept = "application/xml"
              }
              parameter none = setting 'none'

              %s

              get entry "https://source.test/does-not-exist" {
                accept 200..299
              }
            }
            """;

    static final String ONE_GET = """
            get page "https://source.test/events?position=1" {
                items xpath '/feed/entry' key xpath '/entry/id' {
                  call entry()
                }
              }""";

    static final String IN_A_FEED = """
            feed page "https://source.test/events?position=${from}" {
                start from = 1
                items xpath '/feed/entry' key xpath '/entry/id' {
                  call entry()
                }
                next from = none
              }""";

    // a case whose pool has more threads than a page has entries (8 for 5), whatever the machine: every entry of the
    // page then starts before the first one has failed. With fewer threads than entries, the entries that wait for a
    // thread run no step once one has failed (ErrorPinsTest pins that), so the number of requests would follow the
    // machine's processors: the pool's default size is processors + 2
    EngineCase everyEntryStartsCase() {
        EngineCase engineCase = feedCase();
        engineCase.settings().configure("data.collector.worker.threads", "8");
        return engineCase;
    }

    // the run failed with the refusal of an entry, as the last cause; in a feed the failure is wrapped once more
    static void assertEveryEntryFailed(EngineCase engineCase, Ending ending, boolean inAFeed) throws InterruptedException {
        assertEquals(WorkerStatus.FAILED, ending.status());
        List<String> chain = ending.causes();
        assertEquals(inAFeed ? 3 : 2, chain.size(), chain::toString);
        assertEquals(inAFeed, chain.getFirst().startsWith("CompletionException: java.lang.IllegalStateException: No response received"),
                chain::toString);
        assertTrue(chain.get(chain.size() - 2).startsWith("IllegalStateException: No response received"), chain::toString);
        assertTrue(chain.getLast().startsWith("HttpErrorException: ") && chain.getLast().contains("[404]"), chain::toString);
        List<String> requests = engineCase.source().lines();
        assertEquals(FIRST_PAGE, requests.getFirst());
        // X23: the first entry to fail cancels the others, so the attempts are those of the failed entry and those the
        // others sent before the cancel, which the timing decides
        int attempts = Collections.frequency(requests, DOES_NOT_EXIST);
        assertTrue(attempts >= 3 && attempts <= 15, () -> "the failed entry's three attempts, at most 15: " + requests);
        assertEquals(attempts + 1, requests.size(), requests::toString);
        assertEquals(List.of(), engineCase.positions(TOPIC));
    }

    // the feed joins the page's entries, so a failing entry fails the run. D6: only inside a feed is the failure
    // wrapped in a CompletionException (three causes here, two outside a feed, in the test below)
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAFailingEntryFailsThePagination() throws Exception {
        try (EngineCase engineCase = everyEntryStartsCase()) {
            assertEveryEntryFailed(engineCase, engineCase.run(FAILING_ENTRIES.formatted(IN_A_FEED)), true);
            assertEquals(List.of(), engineCase.pages(TOPIC));
        }
    }

    // #24: outside a feed, the run waits for the entries it started, so a failing entry fails it too
    @Test
    @Timeout(120)
    void thatAFailingEntryFailsTheWorker() throws Exception {
        try (EngineCase engineCase = everyEntryStartsCase()) {
            assertEveryEntryFailed(engineCase, engineCase.run(FAILING_ENTRIES.formatted(ONE_GET)), false);
        }
    }

    // a run of the feed with an entry limit of 12, read ahead five pages
    static final String LIMITED = """
            specification FAN-OUT "pages" {
              uses api 1, xpath 1, regex 1
              topic "fan-out"
              source "https://source.test" {
                header accept = "application/xml"
              }
              parameter nextPosition = "1"

              feed loop "https://source.test/events?position=${fromPosition}" {
                start fromPosition = "${nextPosition}"
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                }
                next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
              }
            }
            """;

    // a run with the task's limit of 12 and a read-ahead of 5
    List<String> limitedRun() throws InterruptedException {
        try (EngineCase engineCase = feedCase()) {
            engineCase.settings().stopAtNumberOfIterations(12).readAhead(5);
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(LIMITED).status());
            return engineCase.positions(TOPIC);
        }
    }

    // each run counts its own entries against its own limit (#66): a second run, after the first has counted past the
    // limit, ends at the same position. The limit of 12 counts the five entries of the first page, one for the second
    // page and its five entries, and one for the third page: ten entries are published (E14, X9)
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatEachWorkerCountsItsOwnIterations() throws Exception {
        List<String> first = limitedRun();
        List<String> second = limitedRun();

        assertEquals(IntStream.rangeClosed(1, 10).mapToObj(String::valueOf).toList(), first);
        assertEquals(first, second);
    }
}
