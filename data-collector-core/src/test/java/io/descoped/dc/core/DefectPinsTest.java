package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Observer;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Defects of the engine that were found by reading, reproduced (plan row 0.5c). Each test is the text of a
 * specification (EngineCase) against a source it scripts, and pins the defect as it is, so the row that fixes it
 * changes the test on purpose. C4 is in EngineShapePinsTest; N7 and K2 need the server module
 * (DisagreeingMarksPinTest, SharedTopicPinTest). C9 and C10 are fixed (plan row 0.6): their tests now hold the fix.
 *
 * - C3 (X1, C14): a paginate without read-ahead (the default, 0) never reads ahead, so it stops after a first page
 *   that is not the last, and waits for ever. C6 (X2, E8) shows too: a stop does not end the wait; an interrupt does.
 * - C5 (X3): a position that stores no content is never completed. The positions after it stay buffered and are
 *   dropped at the end, and the run still reports COMPLETED.
 * - C9 (D1, D5): the steps after a failed step of a function ran on. Now the first failure ends the function.
 * - C10 (L1): a start observer that throws left the observers before it without their finish. Now each observer
 *   that started hears the end.
 */
@ExtendWith(TestServerExtension.class)
class DefectPinsTest {

    static final String LIST_REQUEST = "GET /list";
    static final String PART_1001 = "GET /part/1001";
    static final String C10 = "C10";
    static final String FIRST_PAGE = "GET /items?page=0";
    static final String LIST = "/list";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    // pages of 2, 1 and 0 entries
    static final List<String> PAGES = List.of("""
            {"items": [{"id": "1001"}, {"id": "1002"}], "page": {"number": 0}}""", """
            {"items": [{"id": "1003"}], "page": {"number": 1}}""", """
            {"items": [], "page": {"number": 2}}""");
    // three items; the second has no parts
    static final String ITEMS_WITH_PARTS = """
            {"items": [{"id": "1001", "parts": [{"name": "a"}]}, {"id": "1002", "parts": []}, {"id": "1003", "parts": [{"name": "c"}]}]}""";
    static final String PART = """
            {"part": "a part"}""";
    static final String SPECIFICATION_LABEL = "specification";
    static final String FIRST_START = "first start";

    @Inject
    TestServer testServer;

    static Answer pages(Received request) {
        return "/items".equals(request.path())
                ? Answer.json(PAGES.get(Integer.parseInt(request.query("page"))))
                : Answer.json(404, NOT_FOUND);
    }

    // the list and the parts a and c; every other part is not found (404)
    static Answer parts(Received request) {
        if (LIST.equals(request.path())) {
            return Answer.json(ITEMS_WITH_PARTS);
        }
        return "/part/a".equals(request.path()) || "/part/c".equals(request.path())
                ? Answer.json(PART)
                : Answer.json(404, NOT_FOUND);
    }

    // ---- C3: no read-ahead ----

    // the pages of RecordedSourceTest, without its read-ahead
    static final String WITHOUT_READ_AHEAD = """
            specification C3 "no read-ahead" {
              topic "c3"
              var nextPage = ${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                keep-pages
                call page()
              }

              get page "https://source.test/items?page=${fromPage}" {
                next nextPage = jq '.page.number' as currentPage | ${cast.toLong(currentPage) + 1}
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    // the hang is pinned by a bounded fact: the first page is published, and two seconds later (two rounds of the
    // paginate's wait) the source has still seen one request and the run has not ended. A stop does not end the wait
    // either (C6); only an interrupt of the run's thread does, and the run fails with it as the cause. On the engine
    // that runs the model (X1 in docs/new-engine.md), read-ahead 0 reads one page at a time and the run completes
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAPaginateWithoutReadAheadStopsAfterItsFirstPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefectPinsTest::pages);
            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.COMPLETED, engineCase.run(WITHOUT_READ_AHEAD).status());
                assertEquals(List.of(FIRST_PAGE, "GET /items?page=1", "GET /items?page=2"), engineCase.source().lines());
                assertEquals(List.of("1001", "1002", "1003"), engineCase.positions("c3"));
                assertEquals(List.of("0", "1"), engineCase.positions("c3-pages"));
                return;
            }
            EngineCase.Run run = engineCase.start(WITHOUT_READ_AHEAD);
            try {
                EngineCase.await(() -> "1002".equals(engineCase.store().lastPosition("c3")), "the first page is published");

                run.thread().join(2000);
                assertTrue(run.thread().isAlive(), "the run waits for a page nobody fetches");
                assertEquals(List.of(FIRST_PAGE), engineCase.source().lines(), "the second page is never asked for");

                run.stop();
                run.thread().join(2000);
                assertTrue(run.thread().isAlive(), "a stop does not end the wait (C6)");
                assertFalse(run.hasEnded(), "no observer has heard the end");
            } finally {
                run.thread().interrupt();
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.FAILED, ending.status());
            assertEquals(List.of("RuntimeException: java.lang.InterruptedException", "InterruptedException: null"),
                    ending.causes(), "the interrupt ends the run with a failure");
            assertEquals(List.of("1001", "1002"), engineCase.positions("c3"));
            assertEquals(List.of("0"), engineCase.positions("c3-pages"), "the first page is kept before the wait");
            assertEquals(List.of(FIRST_PAGE), engineCase.source().lines());
        }
    }

    // ---- C5: a position without content ----

    // three items; the second has no parts, so nothing is stored at 1002. The part of 1003 is fetched and buffered,
    // and never published. On the engine that runs the model (X3 in docs/new-engine.md), 1002 is no message and holds
    // nothing back: 1001 and 1003 are published
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAPositionWithoutContentHoldsBackEveryPositionAfterIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefectPinsTest::parts);
            Ending ending = engineCase.run("""
                    specification C5 "a position without content" {
                      topic "c5"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          each jq '.parts[]' {
                            call part(name = jq '.name')
                          }
                        }
                      }

                      get part "https://source.test/part/${name}" {
                        store part
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status(), "the run reports COMPLETED");
            assertNull(ending.failure());
            List<String> requests = engineCase.source().lines();
            assertEquals(LIST_REQUEST, requests.getFirst());
            assertEquals(List.of(LIST_REQUEST, "GET /part/a", "GET /part/c"), requests.stream().sorted().toList(),
                    "the part of 1003 is fetched, once");
            List<EngineCase.Message> messages = engineCase.messages("c5");
            assertEquals(EngineCase.onTheModelEngine() ? List.of("1001", "1003") : List.of("1001"),
                    messages.stream().map(EngineCase.Message::position).toList(),
                    "1002 has no content, and 1003 is dropped with it on today's engine");
            assertEquals(PART, messages.getFirst().text("part"));
        }
    }

    // ---- C9: the first failed step ends the function ----

    // the first step of "list" asks for a part the source does not have (404, refused on each of three attempts), so
    // the function fails there: the step after it is not run, and the refusal is the cause of the failure
    @Test
    @Timeout(120)
    void thatTheFirstFailedStepEndsTheOperation() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefectPinsTest::parts);
            Ending ending = engineCase.run("""
                    specification C9 "a step after a failed step" {
                      topic "c9"

                      get list "https://source.test/list" {
                        call part(name = jq '.items[0].id')
                        call part(name = jq '.items[0].parts[0].name')
                      }

                      get part "https://source.test/part/${name}" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertEquals(2, chain.size(), chain::toString);
            assertTrue(chain.get(0).startsWith("IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(1).startsWith("HttpErrorException: ") && chain.get(1).contains("[404]"),
                    () -> "with the last refusal as its cause (C7): " + chain);
            assertEquals(List.of(LIST_REQUEST, PART_1001, PART_1001, PART_1001),
                    engineCase.source().lines(), "three attempts, and the step after the failed one is not run");
        }
    }

    // ---- C10: observers that throw ----

    // the finishes the engine has counted for a specification, of every outcome
    static double finished(String specification) {
        return List.of("COMPLETED", "FAILED", "CANCELED").stream()
                .mapToDouble(outcome -> MetricSamples.value("dc_worker_finished_total",
                        new String[]{SPECIFICATION_LABEL, "status"}, new String[]{specification, outcome}))
                .sum();
    }

    static final String ONE_REQUEST = """
            specification %s "an observer that throws" {
              topic "c10"

              get list "https://source.test/list" {
              }
            }
            """;

    // the second observer throws at start: the first has started and is told that the run failed, and so is the
    // engine's own observer, which is before both, and the case's. The one that threw never started, so it hears
    // nothing. Before, no observer heard the end, and the server kept the specification as running until it was
    // restarted (C10)
    @Test
    @Timeout(120)
    void thatAStartObserverThatThrowsStillEndsTheRunForTheObserversBeforeIt() throws Exception {
        String[] label = {SPECIFICATION_LABEL};
        String[] value = {C10};
        double startedBefore = MetricSamples.value("dc_worker_started_total", label, value);
        double finishedBefore = finished(C10);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefectPinsTest::parts);
            List<String> events = Collections.synchronizedList(new ArrayList<>());
            engineCase.settings()
                    .observer(new Observer(() -> events.add(FIRST_START), status -> events.add("first finish " + status)))
                    .observer(new Observer(() -> {
                        throw new IllegalStateException("the second start observer fails");
                    }, status -> events.add("second finish " + status)));
            Ending ending = engineCase.run(ONE_REQUEST.formatted(C10));

            assertEquals(Status.FAILED, ending.status(), "the case's observer hears the end");
            assertEquals(List.of("IllegalStateException: the second start observer fails"), ending.causes());
            assertEquals(List.of(FIRST_START, "first finish FAILED"), events,
                    "the observer that started hears the end, the one that threw does not");
            assertEquals(List.of(), engineCase.source().lines(), "the specification never ran");
            assertEquals(1, MetricSamples.value("dc_worker_started_total", label, value) - startedBefore,
                    "the engine counted the start");
            assertEquals(1, finished(C10) - finishedBefore, "and the finish");
        }
    }

    // a finish observer that throws an Error does not keep the observers before it from hearing the end; the Error
    // reaches the caller as it is
    @Test
    @Timeout(120)
    void thatAFinishObserverThatThrowsAnErrorStillEndsTheRunForTheObserversBeforeIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefectPinsTest::parts);
            List<String> events = Collections.synchronizedList(new ArrayList<>());
            engineCase.settings()
                    .observer(new Observer(() -> events.add(FIRST_START), status -> events.add("first finish " + status)))
                    .observer(new Observer(() -> events.add("second start"), status -> {
                        throw new LinkageError("the second finish observer fails");
                    }));
            Ending ending = engineCase.run(ONE_REQUEST.formatted("C10-ERROR"));

            assertEquals(Status.COMPLETED, ending.status(), "the case's observer hears the end");
            assertEquals(List.of("LinkageError: the second finish observer fails"), ending.causes());
            assertEquals(List.of(FIRST_START, "second start", "first finish COMPLETED"), events,
                    "the first observer hears the end");
            assertEquals(List.of(LIST_REQUEST), engineCase.source().lines());
        }
    }
}
