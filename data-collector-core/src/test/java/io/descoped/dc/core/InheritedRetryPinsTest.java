package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A "retry while" that requests under it inherit, written as text (EngineCase) against a source it scripts (plan row
 * 0.5b), on the engine as it is: a later row that changes it changes its pin on purpose.
 *
 * - N2 (F15, X17): a request with "retry while" passes its rule to every request under it, so a request of a function
 *   called from its items follows the rule too. The test also shows C4 fixed: an answer that fails validation on
 *   every attempt fails the run.
 */
class InheritedRetryPinsTest {

    static final String ITEMS = """
            {"items": [{"id": "1001"}, {"id": "1002"}]}""";
    static final String DOC = """
            {"document": "a document"}""";
    static final String FAILED = """
            {"error": "failed"}""";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final String DOC_1002 = "/n2/doc/1002";
    static final String DOC_1002_REQUEST = "GET /n2/doc/1002";

    // the list and the documents; the document of 1002 answers 404 the first time and 500 after that
    static Answer documents(Received request) {
        String path = request.path();
        if (DOC_1002.equals(path)) {
            return request.repeat() == 0 ? Answer.json(404, NOT_FOUND) : Answer.json(500, FAILED);
        }
        if (path.startsWith("/n2/doc/")) {
            return Answer.json(DOC);
        }
        return "/n2/list".equals(path) ? Answer.json(ITEMS) : Answer.json(404, NOT_FOUND);
    }

    // "list" has the rule, "doc" under it has none. The document of 1002 answers 404, then 500. The 404 is waited on
    // (50 ms) and asked again, which only the rule does (a 404 that failed validation would be one of the three
    // attempts, and the run would fail after three requests). Then 500 fails validation on each of the three attempts,
    // and the run fails at that entry with the refusal as the cause; before, the last answer was stored as the
    // document (C4).
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAGetUnderAGetWithRetryWhileFollowsTheRuleToo() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(InheritedRetryPinsTest::documents);
            Ending ending = engineCase.run("""
                    specification SHAPES "nested retry while" {
                      uses api 1, jq 1
                      topic "n2"

                      get list "https://source.test/n2/list" {
                        retry while 404 every 50ms
                        items jq '.items[]' key jq '.id' {
                          store entry
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "https://source.test/n2/doc/${id}" {
                        store doc
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertEquals(2, chain.size(), chain::toString);
            assertTrue(chain.get(0).startsWith("IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(1).startsWith("HttpErrorException: ") && chain.get(1).contains("[500]"),
                    () -> "the last refusal is its cause, and names the status (C7): " + chain);

            List<Received> doc1002 = engineCase.source().requests().stream().filter(request -> DOC_1002.equals(request.path())).toList();
            assertEquals(List.of("GET /n2/doc/1001", DOC_1002_REQUEST, DOC_1002_REQUEST, DOC_1002_REQUEST,
                            DOC_1002_REQUEST, "GET /n2/list"), engineCase.source().lines().stream().sorted().toList(),
                    "one 404 the inherited rule waits on, then 500 on each of three attempts");
            assertTrue(Duration.between(doc1002.get(0).at(), doc1002.get(1).at()).toMillis() >= 50,
                    "the rule waits 50 ms after the 404");

            List<Message> messages = engineCase.messages("n2");
            assertEquals(List.of("1001"), messages.stream().map(Message::position).toList(),
                    "the entry before it is published, the refused one is not");
            assertEquals(DOC, messages.getFirst().text("doc"));
        }
    }
}
