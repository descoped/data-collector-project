package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * A name of a text whose value is null fails the step: the URL, a request header and a body text before the request
 * is sent, a content key and a state value before anything is published. The message names the field and the name,
 * never a value. Before, the null became the text null (?q=null, Bearer null). Each test is the text of a
 * specification (EngineCase) against the scripted source, which answers /items with two items; the parameter absent
 * reads a setting that is not set, and token one that is.
 */
@ExtendWith(TestServerExtension.class)
class TemplateNullTest {

    static final String TOPIC = "nulls";
    static final String ABSENT = "absent";
    static final String SECRET = "s3cr3t";
    static final String EVALUATION_EXCEPTION = "EvaluationException: ";

    // a GET of /items that stores each item at its id; the blank is the store
    static final String ITEMS = """
            specification NULLS "a null in a template" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "nulls"
              parameter token  = setting 'token'
              parameter absent = setting 'absent'

              get items "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  %s
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    static EngineCase nullsCase(TestServer testServer) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> Answer.json("""
                {"items": [{"id": "1001"}, {"id": "1002"}]}"""));
        engineCase.settings().configure("spec.token", SECRET);
        return engineCase;
    }

    // runs a text that must fail, and gives the message of the EvaluationException among the failure's causes; no
    // cause holds the secret
    static String failure(EngineCase engineCase, String text) throws InterruptedException {
        Ending ending = engineCase.run(text);
        assertEquals(WorkerStatus.FAILED, ending.status());
        List<String> causes = ending.causes();
        assertFalse(causes.stream().anyMatch(cause -> cause.contains(SECRET)), causes::toString);
        return causes.stream()
                .filter(cause -> cause.startsWith(EVALUATION_EXCEPTION))
                .map(cause -> cause.substring(EVALUATION_EXCEPTION.length()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("a null in a template fails the step: " + causes));
    }

    static String message(String name, String field) {
        return "The name " + name + " in " + field + " is null: a null cannot be written into a text";
    }

    // the request /start?q=null is never sent
    @Test
    @Timeout(120)
    void thatANullInTheUrlFailsBeforeTheRequest() throws Exception {
        try (EngineCase engineCase = nullsCase(testServer)) {
            String failure = failure(engineCase, """
                    specification NULLS "a null in a template" {
                      uses api 1
                      topic "nulls"
                      parameter token  = setting 'token'
                      parameter absent = setting 'absent'

                      get start "https://source.test/start?q=${absent}" {
                      }
                    }
                    """);

            assertEquals(message(ABSENT, "url"), failure);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // Bearer null is never sent; the message holds neither the token before the null nor any value
    @Test
    @Timeout(120)
    void thatANullInARequestHeaderFailsBeforeTheRequest() throws Exception {
        try (EngineCase engineCase = nullsCase(testServer)) {
            String failure = failure(engineCase, """
                    specification NULLS "a null in a template" {
                      uses api 1
                      topic "nulls"
                      parameter token  = setting 'token'
                      parameter absent = setting 'absent'

                      get start "https://source.test/start" {
                        header Authorization = "Bearer ${token}${absent}"
                      }
                    }
                    """);

            assertEquals(message(ABSENT, "headers[Authorization]"), failure);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    @Test
    @Timeout(120)
    void thatANullInABodyTextFailsBeforeTheRequest() throws Exception {
        try (EngineCase engineCase = nullsCase(testServer)) {
            String failure = failure(engineCase, """
                    specification NULLS "a null in a template" {
                      uses api 1
                      topic "nulls"
                      parameter token  = setting 'token'
                      parameter absent = setting 'absent'

                      post start "https://source.test/start" {
                        body form "user=${absent}"
                      }
                    }
                    """);

            assertEquals(message(ABSENT, "text"), failure);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    @Test
    @Timeout(120)
    void thatANullInAContentKeyFailsBeforeAnythingIsPublished() throws Exception {
        try (EngineCase engineCase = nullsCase(testServer)) {
            String failure = failure(engineCase, ITEMS.formatted("store \"key-${absent}\""));

            assertEquals(message(ABSENT, "contentKey"), failure);
            assertEquals(List.of("GET /items"), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    @Test
    @Timeout(120)
    void thatANullInAStateValueFailsBeforeAnythingIsPublished() throws Exception {
        try (EngineCase engineCase = nullsCase(testServer)) {
            String failure = failure(engineCase, ITEMS.formatted("""
                    store entry with {
                        note = "${absent}"
                      }"""));

            assertEquals(message(ABSENT, "state[note]"), failure);
            assertEquals(List.of("GET /items"), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(0, engineCase.store().monitor().build().activePositionCount, "nothing is left buffered");
        }
    }
}
