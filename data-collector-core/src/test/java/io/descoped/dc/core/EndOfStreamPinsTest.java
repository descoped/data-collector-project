package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The end of a stream, written as text (EngineCase) against a source it scripts (plan row 0.5b).
 *
 * - C9: an answer with no items is the end of the stream: the steps after the items do not run. A failed step ends
 *   them too, with the failure: FailedStepPinsTest.
 */
class EndOfStreamPinsTest {

    static final String ITEMS = """
            {"items": [{"id": "1001"}, {"id": "1002"}]}""";
    static final String NO_ITEMS = """
            {"items": []}""";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final String FROM_LAST = "GET /c11/items?from=1002";

    // the items from a position, which have none after 1002, and the list the step after the items would ask for
    static Answer items(Received request) {
        String path = request.path();
        if ("/c11/items".equals(path)) {
            return Answer.json("0".equals(request.query("from")) ? ITEMS : NO_ITEMS);
        }
        return "/n5/list".equals(path) ? Answer.json(ITEMS) : Answer.json(404, NOT_FOUND);
    }

    // an answer with no items is the end of the stream: not a failure, and the steps after the items are not run on
    // the empty answer (before row 0.6 they were)
    @Test
    @Timeout(120)
    void thatAnEndOfStreamEndsTheStepsWithoutFailingTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(EndOfStreamPinsTest::items);
            Ending ending = engineCase.run("""
                    specification SHAPES "end of stream" {
                      uses api 1, jq 1
                      topic "eos"

                      get empty "https://source.test/c11/items?from=1002" {
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        call after()
                      }

                      get after "https://source.test/n5/list" {
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals(List.of(FROM_LAST), engineCase.source().lines(), "the step after the items is not run");
            assertEquals(List.of(), engineCase.positions("eos"));
        }
    }
}
