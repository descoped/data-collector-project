package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * A position that stores no content, written as text (EngineCase) against a source it scripts (plan row 0.5c).
 *
 * - C5 (X3): a position that stored no content was never completed. The positions after it stayed buffered and were
 *   dropped at the end, and the run still reported COMPLETED. Now it is no message and holds nothing back.
 */
class PositionWithoutContentPinsTest {

    static final String LIST_REQUEST = "GET /list";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    // three items; the second has no parts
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

    // three items; the second has no parts, so nothing is stored at 1002: 1002 is no message and holds nothing back,
    // and 1001 and 1003 are published
    @Test
    @Timeout(120)
    void thatAPositionWithoutContentHoldsNothingBack() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(PositionWithoutContentPinsTest::parts);
            Ending ending = engineCase.run("""
                    specification C5 "a position without content" {
                      uses api 1, jq 1
                      topic "c5"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          each jq '.parts[]' {
                            call part(name = jq '.name')
                          }
                        }
                      }

                      get part(name) "https://source.test/part/${name}" {
                        store part
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status(), "the run reports COMPLETED");
            assertNull(ending.failure());
            List<String> requests = engineCase.source().lines();
            assertEquals(LIST_REQUEST, requests.getFirst());
            assertEquals(List.of(LIST_REQUEST, "GET /part/a", "GET /part/c"), requests.stream().sorted().toList(),
                    "the part of 1003 is fetched, once");
            List<Message> messages = engineCase.messages("c5");
            assertEquals(List.of("1001", "1003"), messages.stream().map(Message::position).toList(),
                    "1002 has no content");
            assertEquals(PART, messages.getFirst().text("part"));
        }
    }
}
