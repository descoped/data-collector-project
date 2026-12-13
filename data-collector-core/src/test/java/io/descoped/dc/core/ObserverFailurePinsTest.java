package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Observer;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Observers that throw, written as text (EngineCase) against a source it scripts (plan row 0.5c).
 *
 * - C10 (L1): a start observer that threw left the observers before it without their finish. Now each observer that
 *   started hears the end (plan row 0.6).
 */
class ObserverFailurePinsTest {

    static final String LIST_REQUEST = "GET /list";
    static final String C10 = "C10";
    static final String SPECIFICATION_LABEL = "specification";
    static final String FIRST_START = "first start";

    // the finishes the engine has counted for a specification, of every outcome
    static double finished(String specification) {
        return List.of("COMPLETED", "FAILED", "CANCELED").stream()
                .mapToDouble(outcome -> MetricSamples.value("dc_worker_finished_total",
                        new String[]{SPECIFICATION_LABEL, "status"}, new String[]{specification, outcome}))
                .sum();
    }

    static final String ONE_REQUEST = """
            specification %s "an observer that throws" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "c10"

              get list "https://source.test/list" {
              }
            }
            """;

    // the list, whose body no step reads
    static EngineCase listCase() {
        EngineCase engineCase = EngineCase.of();
        engineCase.source().script(request -> Answer.json("""
                {"items": []}"""));
        return engineCase;
    }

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
        try (EngineCase engineCase = listCase()) {
            List<String> events = Collections.synchronizedList(new ArrayList<>());
            engineCase.settings()
                    .observer(new Observer(() -> events.add(FIRST_START), status -> events.add("first finish " + status)))
                    .observer(new Observer(() -> {
                        throw new IllegalStateException("the second start observer fails");
                    }, status -> events.add("second finish " + status)));
            Ending ending = engineCase.run(ONE_REQUEST.formatted(C10));

            assertEquals(RunStatus.FAILED, ending.status(), "the case's observer hears the end");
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
        try (EngineCase engineCase = listCase()) {
            List<String> events = Collections.synchronizedList(new ArrayList<>());
            engineCase.settings()
                    .observer(new Observer(() -> events.add(FIRST_START), status -> events.add("first finish " + status)))
                    .observer(new Observer(() -> events.add("second start"), status -> {
                        throw new LinkageError("the second finish observer fails");
                    }));
            Ending ending = engineCase.run(ONE_REQUEST.formatted("C10-ERROR"));

            assertEquals(RunStatus.COMPLETED, ending.status(), "the case's observer hears the end");
            assertEquals(List.of("LinkageError: the second finish observer fails"), ending.causes());
            assertEquals(List.of(FIRST_START, "second start", "first finish COMPLETED"), events,
                    "the first observer hears the end");
            assertEquals(List.of(LIST_REQUEST), engineCase.source().lines());
        }
    }
}
