package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A failed step of a function, written as text (EngineCase) against a source it scripts (plan row 0.5c).
 *
 * - C9 (D1, D5): the steps after a failed step of a function ran on. Now the first failure ends the function (plan
 *   row 0.6). An answer with no items ends the steps too, without a failure: EndOfStreamPinsTest.
 */
class FailedStepPinsTest {

    static final String LIST_REQUEST = "GET /list";
    static final String PART_1001 = "GET /part/1001";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final String ITEMS_WITH_PARTS = """
            {"items": [{"id": "1001", "parts": [{"name": "a"}]}, {"id": "1002", "parts": []}, {"id": "1003", "parts": [{"name": "c"}]}]}""";
    static final String PART = """
            {"part": "a part"}""";

    // the list and the parts a and c; every other part is not found (404)
    static Answer parts(Received request) {
        if ("/list".equals(request.path())) {
            return Answer.json(ITEMS_WITH_PARTS);
        }
        return "/part/a".equals(request.path()) || "/part/c".equals(request.path())
                ? Answer.json(PART)
                : Answer.json(404, NOT_FOUND);
    }

    // the first step of "list" asks for a part the source does not have (404, refused on each of three attempts), so
    // the function fails there: the step after it is not run, and the refusal is the cause of the failure
    @Test
    @Timeout(120)
    void thatTheFirstFailedStepEndsTheOperation() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(FailedStepPinsTest::parts);
            Ending ending = engineCase.run("""
                    specification C9 "a step after a failed step" {
                      uses api 1, jq 1
                      topic "c9"

                      get list "https://source.test/list" {
                        call part(name = jq '.items[0].id')
                        call part(name = jq '.items[0].parts[0].name')
                      }

                      get part(name) "https://source.test/part/${name}" {
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertEquals(2, chain.size(), chain::toString);
            assertTrue(chain.get(0).startsWith("IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(1).startsWith("HttpErrorException: ") && chain.get(1).contains("[404]"),
                    () -> "with the last refusal as its cause (C7): " + chain);
            assertEquals(List.of(LIST_REQUEST, PART_1001, PART_1001, PART_1001),
                    engineCase.source().lines(), "three attempts, and the step after the failed one is not run");
        }
    }
}
