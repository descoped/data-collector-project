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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a stop and the entry limit do (group E of the engine inventory, and X9, X16, X21 of
 * its odd behaviours), written as text on EngineCase. Each pins what the engine does, also where that looks wrong; a
 * test of an odd behaviour carries the tag "odd" and names its id. A run is stopped as the server stops a task.
 */
@ExtendWith(TestServerExtension.class)
class StopPinsTest {

    static final String TOPIC = "stop";
    static final String GET = "GET";
    static final String THREADS = "data.collector.worker.threads";
    static final String SLOW = "/slow";
    static final String POLL = "/poll";
    static final String PAGE_0 = "/items?page=0";
    static final String DOC_2 = "/doc/2";
    static final String COMPLETION = "CompletionException";
    static final String TERMINATION = "TerminationException";
    static final String DOC = """
            {"doc": true}""";

    @Inject
    TestServer testServer;

    static List<String> get(String... targets) {
        return Arrays.stream(targets).map(target -> GET + " " + target).toList();
    }

    static long count(EngineCase engineCase, String target) {
        return engineCase.source().lines().stream().filter((GET + " " + target)::equals).count();
    }

    // E5, X21: a run with no feed and no items sees a stop: the second of three chained calls is held, the run is
    // stopped, the stop aborts the held call, and the run is canceled while the source still holds the call
    @Test
    @Timeout(120)
    void thatAStopEndsARunWithoutItems() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            ScriptedSource.Hold second = engineCase.source().hold(GET, "/second");
            Run run = engineCase.start("""
                    specification STOP "a chain" {
                      uses api 1
                      topic "stop"

                      get first "https://source.test/first" {
                        call second()
                      }

                      get second "https://source.test/second" {
                        call third()
                      }

                      get third "https://source.test/third" {
                      }
                    }
                    """);
            Ending ending;
            try {
                assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "the second call is sent");
                run.stop();
                ending = run.awaitEnd();
            } finally {
                second.release();
            }
            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertEquals(List.of(TERMINATION), ending.kinds());
            assertEquals(get("/first", "/second"), engineCase.source().lines());
        }
    }

    // E5, W4: items outside a feed do see a stop, at their start and after each step: 2's document is held, 1 is
    // published and 3 has asked for its document; after the stop, 2 stores nothing, so nothing after 1 is published,
    // and the run is canceled. Four threads: the three items run at once (the list's own request runs on the run's
    // thread), so 3 asks for its document while 2 is held
    @Test
    @Timeout(120)
    void thatItemsOutsideAFeedSeeAStop() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(THREADS, "4");
            engineCase.source().script(request -> Answer.json("/list".equals(request.path()) ? """
                    {"items": [{"id": "1"}, {"id": "2"}, {"id": "3"}]}""" : DOC));
            ScriptedSource.Hold second = engineCase.source().hold(GET, DOC_2);
            Run run = engineCase.start("""
                    specification STOP "items" {
                      uses api 1, jq 1
                      topic "stop"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }
                    }
                    """);
            try {
                assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "2 asks for its document");
                EngineCase.await(() -> "1".equals(engineCase.store().lastPosition(TOPIC)) && count(engineCase, "/doc/3") == 1,
                        "1 is published and 3 has asked for its document");
                run.stop();
            } finally {
                second.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertTrue(ending.isStopped(), ending.causes()::toString);
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
        }
    }

    // a stop holds from the moment it has returned: 1's document is not answered until the source itself has stopped
    // the run, while the items after it are busy asking for theirs, so nothing can be written before the stop. The
    // answer then comes to an item of a stopped run: it starts no step, and nothing is written at all. Ten runs, since
    // an engine that only passes the stop on to its threads, one after the other, loses this race now and then on a
    // busy machine, and writes after the stop
    @Test
    @Timeout(120)
    void thatNothingIsWrittenOnceAStopHasReturned() throws Exception {
        String list = IntStream.rangeClosed(1, 400).mapToObj(id -> "{\"id\": \"" + id + "\"}")
                .collect(Collectors.joining(", ", "{\"items\": [", "]}"));
        for (int round = 1; round <= 10; round++) {
            try (EngineCase engineCase = EngineCase.of(testServer)) {
                engineCase.configure(THREADS, "8");
                CompletableFuture<Run> started = new CompletableFuture<>();
                engineCase.source().script(request -> {
                    if ("/doc/1".equals(request.path())) {
                        EngineCase.await(() -> engineCase.source().requests().size() >= 200, "the items are under way");
                        started.join().stop();
                    }
                    return Answer.json("/list".equals(request.path()) ? list : DOC);
                });
                Run run = engineCase.start("""
                        specification STOP "items" {
                          uses api 1, jq 1
                          topic "stop"

                          get list "https://source.test/list" {
                            items jq '.items[]' key jq '.id' {
                              call doc(id = jq '.id')
                              store item
                            }
                          }

                          get doc(id) "https://source.test/doc/${id}" {
                          }
                        }
                        """);
                started.complete(run);
                Ending ending = run.awaitEnd();

                String message = "round " + round + ": " + ending.causes();
                assertEquals(WorkerStatus.CANCELED, ending.status(), message);
                assertTrue(ending.isStopped(), message);
                assertEquals(List.of(), engineCase.positions(TOPIC), message);
            }
        }
    }

    // E6: a stop stops a request's attempts: the source never answers, each attempt would time out after 1 s and be
    // tried again; the stop aborts the first attempt and the run is canceled
    @Test
    @Timeout(120)
    void thatAStopAbortsTheRequestInFlightAndItsRetries() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure("data.collector.http.request.timeout.seconds", "1")) {
            engineCase.source().script(request -> Answer.json(DOC));
            ScriptedSource.Hold slow = engineCase.source().hold(GET, SLOW);
            Run run = engineCase.start("""
                    specification STOP "retries" {
                      uses api 1
                      topic "stop"

                      get slow "https://source.test/slow" {
                      }
                    }
                    """);
            Ending ending;
            try {
                assertTrue(slow.awaitArrived(20, TimeUnit.SECONDS), "the first attempt is sent");
                run.stop();
                ending = run.awaitEnd();
            } finally {
                slow.release();
            }

            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertEquals(List.of(TERMINATION), ending.kinds());
            assertEquals(get(SLOW), engineCase.source().lines());
        }
    }

    // E7, X16: a stop ends a retry while loop: the source answers 404 again and again; the stop ends the loop and the
    // run is canceled
    @Test
    @Timeout(120)
    void thatAStopEndsARetryWhileLoop() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(404, """
                    {"status": "not yet"}"""));
            Run run = engineCase.start("""
                    specification STOP "retry while" {
                      uses api 1
                      topic "stop"

                      get poll "https://source.test/poll" {
                        retry while 404 every 50ms
                      }
                    }
                    """);
            EngineCase.await(() -> count(engineCase, POLL) >= 2, "the loop runs");
            run.stop();
            Ending ending = run.awaitEnd();
            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertEquals(List.of(TERMINATION), ending.kinds());
        }
    }

    // ---- E14, X9: the entry limit ----

    static final String LIMITED = """
            specification STOP "limit" {
              uses api 1, jq 1
              topic "stop"
              parameter nextPage = "0"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = "${nextPage}"
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next fromPage = jq '.next'
              }
            }
            """;

    // pages of 10 (positions 10p+1 to 10p+10), five of them, then an empty page
    static Answer pagesOfTen(Received request) {
        int page = Integer.parseInt(request.query("page"));
        if (page >= 5) {
            return Answer.json("""
                    {"items": []}""");
        }
        String items = String.join(", ", IntStream.rangeClosed(10 * page + 1, 10 * page + 10).mapToObj("{\"id\": \"%d\"}"::formatted).toList());
        return Answer.json("""
                {"items": [%s], "next": "%d"}""".formatted(items, page + 1));
    }

    static List<String> positions(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(Integer::toString).toList();
    }

    // runs the feed with the task's limit; it completes
    EngineCase limited(int limit) throws InterruptedException {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(StopPinsTest::pagesOfTen);
        engineCase.settings().stopAtNumberOfIterations(limit);
        assertEquals(WorkerStatus.COMPLETED, engineCase.run(LIMITED).status());
        return engineCase;
    }

    // E14, X9: the limit counts each item fanned out, and each page after the first: limit 26 on pages of 10 writes
    // 24 entries (page 2 is cut after four), keeps the two whole pages and asks for no page after the cut one
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatALimitOf26WritesTwentyFourEntries() throws Exception {
        try (EngineCase engineCase = limited(26)) {
            assertEquals(positions(1, 24), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
            assertEquals(get(PAGE_0, "/items?page=1", "/items?page=2"), engineCase.source().lines());
        }
    }

    // E14, X9: limit 30 writes 28 entries
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatALimitOf30WritesTwentyEightEntries() throws Exception {
        try (EngineCase engineCase = limited(30)) {
            assertEquals(positions(1, 28), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
        }
    }

    // E14: limit 5 cuts the first page after five entries: the page is not kept
    @Test
    @Timeout(120)
    void thatALimitOf5WritesFiveEntries() throws Exception {
        try (EngineCase engineCase = limited(5)) {
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.pages(TOPIC));
            assertEquals(get(PAGE_0), engineCase.source().lines());
        }
    }

    // E14: outside a feed the limit counts the same: limit 5 on one page of 10 writes five entries
    @Test
    @Timeout(120)
    void thatALimitOutsideAFeedWritesThatManyEntries() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(StopPinsTest::pagesOfTen);
            engineCase.settings().stopAtNumberOfIterations(5);
            Ending ending = engineCase.run("""
                    specification STOP "limit" {
                      uses api 1, jq 1
                      topic "stop"
                      get page "https://source.test/items?page=0" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
        }
    }

    // ---- E10, question 9: is a stop ever wrapped twice ----

    // E10: a stop while an item read with json-items is held (an item there is a task that joins the item's own
    // task): the run is canceled, the stop wrapped once. Five threads: the page's thread waits for its items and each
    // item holds two threads (F21), so too few threads would hang the run. The stop waits for 1's document to have
    // come too: one still on its way when the case ends would come to the next case's source
    @Test
    @Timeout(120)
    void thatAStopOfAStreamedItemIsCanceled() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(THREADS, "5");
            engineCase.source().script(request -> Answer.json("/items".equals(request.path())
                    ? """
                    [{"id": "1"}, {"id": "2"}]"""
                    : DOC));
            ScriptedSource.Hold second = engineCase.source().hold(GET, DOC_2);
            Run run = engineCase.start("""
                    specification STOP "json-items" {
                      uses api 1, jq 1
                      topic "stop"
                      parameter nextPage = "0"
                      parameter none     = setting 'none'

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items json-items key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                        next fromPage = none
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }
                    }
                    """);
            try {
                assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "2 asks for its document");
                EngineCase.await(() -> count(engineCase, "/doc/1") == 1, "1 has asked for its document");
                run.stop();
            } finally {
                second.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertEquals(List.of(COMPLETION, TERMINATION), ending.kinds());
        }
    }

    // E10: a stop while the page of a feed called from a function is held: the run is canceled, the stop wrapped once
    @Test
    @Timeout(120)
    void thatAStopOfAFeedCalledFromAFunctionIsCanceled() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": [{"id": "1"}], "next": "1"}"""));
            ScriptedSource.Hold page = engineCase.source().hold(GET, PAGE_0);
            Run run = engineCase.start("""
                    specification STOP "a feed in a call" {
                      uses api 1, jq 1
                      topic "stop"
                      parameter nextPage = "0"

                      get start "https://source.test/start" {
                        call loop()
                      }

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);
            try {
                assertTrue(page.awaitArrived(20, TimeUnit.SECONDS), "page 0 is asked for");
                run.stop();
            } finally {
                page.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertEquals(List.of(COMPLETION, TERMINATION), ending.kinds());
        }
    }
}
