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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a stop and the entry limit do in today's engine (group E of the engine inventory, and X9, X16, X21 of
 * its odd behaviours), written as text on EngineCase. Each pins what the engine does, also where that looks wrong; a
 * test of an odd behaviour carries the tag "odd" and names its id. A run is stopped as the server stops a task.
 */
@ExtendWith(TestServerExtension.class)
class StopPinsTest {

    static final String TOPIC = "stop";
    static final String PAGES_TOPIC = TOPIC + "-pages";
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

    // E5, X21: a run with no paginate and no items never sees a stop: the second of three chained calls is held, the
    // run is stopped, and when the source answers, the third call is sent and the run completes. On the engine that
    // runs the model (X21 in docs/new-engine.md), the stop aborts the held call and the run is canceled
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatARunWithoutItemsIgnoresAStop() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(DOC));
            ScriptedSource.Hold second = engineCase.source().hold(GET, "/second");
            EngineCase.Run run = engineCase.start("""
                    specification STOP "a chain" {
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
                // the engine that runs the model ends while the source still holds the call
                ending = EngineCase.onTheModelEngine() ? run.awaitEnd() : null;
            } finally {
                second.release();
            }
            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.CANCELED, ending.status());
                assertEquals(List.of(TERMINATION), ending.kinds());
                assertEquals(get("/first", "/second"), engineCase.source().lines());
                return;
            }
            ending = run.awaitEnd();

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get("/first", "/second", "/third"), engineCase.source().lines());
        }
    }

    // E5, W4: items outside a paginate do see a stop, at their start and after each step: 2's document is held, 1 is
    // published and 3 has asked for its document; after the stop, 2 stores nothing, so nothing after 1 is published,
    // and the run is canceled. Four threads: the three items run at once (the list's own request runs on the run's
    // thread), so 3 asks for its document while 2 is held
    @Test
    @Timeout(120)
    void thatItemsOutsideAPaginateSeeAStop() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(THREADS, "4");
            engineCase.source().script(request -> Answer.json("/list".equals(request.path()) ? """
                    {"items": [{"id": "1"}, {"id": "2"}, {"id": "3"}]}""" : DOC));
            ScriptedSource.Hold second = engineCase.source().hold(GET, DOC_2);
            EngineCase.Run run = engineCase.start("""
                    specification STOP "items" {
                      topic "stop"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                      }

                      get doc "https://source.test/doc/${id}" {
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

            assertEquals(Status.CANCELED, ending.status());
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
                CompletableFuture<EngineCase.Run> started = new CompletableFuture<>();
                engineCase.source().script(request -> {
                    if ("/doc/1".equals(request.path())) {
                        EngineCase.await(() -> engineCase.source().requests().size() >= 200, "the items are under way");
                        started.join().stop();
                    }
                    return Answer.json("/list".equals(request.path()) ? list : DOC);
                });
                EngineCase.Run run = engineCase.start("""
                        specification STOP "items" {
                          topic "stop"

                          get list "https://source.test/list" {
                            items jq '.items[]' key jq '.id' {
                              call doc(id = jq '.id')
                              store item
                            }
                          }

                          get doc "https://source.test/doc/${id}" {
                          }
                        }
                        """);
                started.complete(run);
                Ending ending = run.awaitEnd();

                String message = "round " + round + ": " + ending.causes();
                assertEquals(Status.CANCELED, ending.status(), message);
                assertTrue(ending.isStopped(), message);
                assertEquals(List.of(), engineCase.positions(TOPIC), message);
            }
        }
    }

    // E6: a stop does not stop a request's retries: the source never answers, each attempt times out after 1 s and
    // is tried again, three attempts in all; the run without a paginate then fails. On the engine that runs the
    // model (E6 in docs/new-engine.md), the stop aborts the first attempt and the run is canceled
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStopDoesNotStopTheRetriesOfARequest() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure("data.collector.http.request.timeout.seconds", "1")) {
            engineCase.source().script(request -> Answer.json(DOC));
            ScriptedSource.Hold slow = engineCase.source().hold(GET, SLOW);
            EngineCase.Run run = engineCase.start("""
                    specification STOP "retries" {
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

            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.CANCELED, ending.status());
                assertEquals(List.of(TERMINATION), ending.kinds());
                assertEquals(get(SLOW), engineCase.source().lines());
                return;
            }
            assertEquals(Status.FAILED, ending.status());
            assertEquals(get(SLOW, SLOW, SLOW), engineCase.source().lines());
            assertEquals(List.of("IllegalStateException", "ExecutionException", "TimeoutException"), ending.kinds(),
                    "the last attempt's timeout is the cause: " + ending.causes());
        }
    }

    // E7, X16: a stop never ends a retry while loop: the source answers 404 again and again; after the stop, the loop
    // goes on (three more requests); once the source answers 200 the loop ends and the run completes. On the engine
    // that runs the model (X16 in docs/new-engine.md), the stop ends the loop and the run is canceled
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStopDoesNotEndARetryWhileLoop() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(404, """
                    {"status": "not yet"}"""));
            EngineCase.Run run = engineCase.start("""
                    specification STOP "retry while" {
                      topic "stop"

                      get poll "https://source.test/poll" {
                        retry while 404 every 50ms
                      }
                    }
                    """);
            try {
                EngineCase.await(() -> count(engineCase, POLL) >= 2, "the loop runs");
                run.stop();
                if (EngineCase.onTheModelEngine()) {
                    Ending ending = run.awaitEnd();
                    assertEquals(Status.CANCELED, ending.status());
                    assertEquals(List.of(TERMINATION), ending.kinds());
                    return;
                }
                long atStop = count(engineCase, POLL);
                EngineCase.await(() -> count(engineCase, POLL) >= atStop + 3, "the loop goes on after the stop");
                assertFalse(run.hasEnded(), "the run has not ended");
            } finally {
                // the source answers, which is the only thing that ends the loop
                engineCase.source().script(request -> Answer.json(DOC));
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.COMPLETED, ending.status());
        }
    }

    // ---- E14, X9: the entry limit ----

    static final String LIMITED = """
            specification STOP "limit" {
              topic "stop"
              limit %d entries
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
                  store item
                }
                next nextPage = jq '.next'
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

    // runs the feed with a limit; it completes
    EngineCase limited(int limit) throws InterruptedException {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(StopPinsTest::pagesOfTen);
        assertEquals(Status.COMPLETED, engineCase.run(LIMITED.formatted(limit)).status());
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
            assertEquals(List.of("0", "1"), engineCase.positions(PAGES_TOPIC));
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
            assertEquals(List.of("0", "1"), engineCase.positions(PAGES_TOPIC));
        }
    }

    // E14: limit 5 cuts the first page after five entries: the page is not kept
    @Test
    @Timeout(120)
    void thatALimitOf5WritesFiveEntries() throws Exception {
        try (EngineCase engineCase = limited(5)) {
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC));
            assertEquals(get(PAGE_0), engineCase.source().lines());
        }
    }

    // E14: outside a paginate the limit counts the same: limit 5 on one page of 10 writes five entries
    @Test
    @Timeout(120)
    void thatALimitOutsideAPaginateWritesThatManyEntries() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(StopPinsTest::pagesOfTen);
            Ending ending = engineCase.run("""
                    specification STOP "limit" {
                      topic "stop"
                      limit 5 entries

                      get page "https://source.test/items?page=0" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
        }
    }

    // ---- E10, question 9: is a stop ever wrapped twice ----

    // E10: a stop while an item read with json-items is held (an item there is a task that joins the item's own
    // task): the run is canceled, the stop wrapped once. Five threads: the page's thread waits for its items and each
    // item holds two threads (F21), so too few threads would hang the run
    @Test
    @Timeout(120)
    void thatAStopOfAStreamedItemIsCanceled() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(THREADS, "5");
            engineCase.source().script(request -> "/items".equals(request.path())
                    ? Answer.json("""
                    [{"id": "1"}, {"id": "2"}]""")
                    : Answer.json(DOC));
            ScriptedSource.Hold second = engineCase.source().hold(GET, DOC_2);
            EngineCase.Run run = engineCase.start("""
                    specification STOP "json-items" {
                      topic "stop"
                      var nextPage = "0"

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        items json-items key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                      }

                      get doc "https://source.test/doc/${id}" {
                      }
                    }
                    """);
            try {
                assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "2 asks for its document");
                run.stop();
            } finally {
                second.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.CANCELED, ending.status());
            assertEquals(List.of(COMPLETION, TERMINATION), ending.kinds());
        }
    }

    // E10: a stop while the page of a paginate called from a function is held: the run is canceled, the stop wrapped
    // once
    @Test
    @Timeout(120)
    void thatAStopOfAPaginateCalledFromAFunctionIsCanceled() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": [{"id": "1"}], "next": "1"}"""));
            ScriptedSource.Hold page = engineCase.source().hold(GET, PAGE_0);
            EngineCase.Run run = engineCase.start("""
                    specification STOP "a paginate in a call" {
                      topic "stop"
                      var nextPage = "0"

                      get start "https://source.test/start" {
                        call loop()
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
                    }
                    """);
            try {
                assertTrue(page.awaitArrived(20, TimeUnit.SECONDS), "page 0 is asked for");
                run.stop();
            } finally {
                page.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.CANCELED, ending.status());
            assertEquals(List.of(COMPLETION, TERMINATION), ending.kinds());
        }
    }
}
