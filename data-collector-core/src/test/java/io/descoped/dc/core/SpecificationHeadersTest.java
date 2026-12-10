package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A header of the specification's source is a template, filled at each request from the specification's parameters,
 * never from the request's own names: each request sends the parameters' value, a header without ${...} is sent as
 * written, a null fails the step before the request (D13), and a secret header's value is masked where a request is
 * shown (D17). A header of the request of the same name is sent too, after the source's. The headers given
 * to the worker are values, sent as written, and only when the specification has none (F2). Each test is the text of
 * a specification (EngineCase) against a source it scripts, and looks at the headers the source got and at the
 * manifest stored with each entry.
 */
@ExtendWith(TestServerExtension.class)
class SpecificationHeadersTest {

    static final String TOPIC = "headers";
    static final String MANIFEST = "manifest.json";
    static final String SECRET = "s3cr3t";
    static final String AUTHORIZATION = "Authorization";
    static final String WORKER_HEADER = "x-worker";
    static final String X_V = "x-v";
    static final String X_BOTH = "x-both";
    static final String REFUSED = "GET /refused";
    static final List<String> REQUESTS = List.of("GET /start", "GET /item/one", "GET /item/two");

    @Inject
    TestServer testServer;

    // start, then the item function twice, with v one and then two; each item request publishes its one item. The
    // headers of the source are put in at the mark.
    static final String TWO_ITEMS = """
            specification HEADERS "the specification's headers" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "headers"
              parameter kind   = "spec"
              parameter token  = setting 'token'
              parameter absent = setting 'absent'
              source "https://source.test" {
                %s
              }

              get start "/start" {
                call item(v = jq '"one"')
                call item(v = jq '"two"')
              }

              get item(v) "/item/${v}" {
                header x-both = "node-${v}"
                items jq '.items[]' key jq '.id' {
                  store entry
                }
              }
            }
            """;

    static Answer headers(Received request) {
        return switch (request.path()) {
            case "/item/one" -> Answer.json("""
                    {"items": [{"id": "1001"}]}""");
            case "/item/two" -> Answer.json("""
                    {"items": [{"id": "1002"}]}""");
            case "/refused" -> Answer.json(401, "{}");
            default -> Answer.json("{}");
        };
    }

    EngineCase headersCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(SpecificationHeadersTest::headers);
        engineCase.settings().configure("spec.token", SECRET);
        return engineCase;
    }

    // the values of a header of the first request of a target the source got, whatever the case of its name
    static List<String> sent(EngineCase engineCase, String target, String name) {
        return values(engineCase.source().requests().stream()
                .filter(request -> request.target().equals(target))
                .findFirst()
                .orElseThrow(), name);
    }

    static List<String> values(Received request, String name) {
        return request.headers().entrySet().stream()
                .filter(header -> header.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(List.of());
    }

    static List<String> manifests(EngineCase engineCase) throws InterruptedException {
        return engineCase.messages(TOPIC).stream().map(message -> message.text(MANIFEST)).toList();
    }

    // each request fills the source's template with the parameter, and its own header with its own v; the literal
    // header is sent as written; the request's own x-both is sent after the source's; the secret header is sent, and
    // masked in the manifest
    @Test
    @Timeout(120)
    void thatASpecificationHeaderIsFilledAtEachRequest() throws Exception {
        try (EngineCase engineCase = headersCase()) {
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(TWO_ITEMS.formatted("""
                    header accept = "application/json"
                        header x-v = "v-${kind}"
                        header x-both = "spec-${kind}"
                        header Authorization = "Bearer ${token}\"""")).status());

            assertEquals(REQUESTS, engineCase.source().lines());
            for (String value : List.of("one", "two")) {
                String target = "/item/" + value;
                assertEquals(List.of("application/json"), sent(engineCase, target, "accept"));
                assertEquals(List.of("v-spec"), sent(engineCase, target, X_V));
                assertEquals(List.of("spec-spec", "node-" + value), sent(engineCase, target, X_BOTH));
                assertEquals(List.of("Bearer " + SECRET), sent(engineCase, target, AUTHORIZATION));
            }
            List<String> manifests = manifests(engineCase);
            assertEquals(2, manifests.size(), manifests::toString);
            for (String manifest : manifests) {
                assertTrue(manifest.contains("\"accept\":\"application/json\""), manifest);
                assertTrue(manifest.contains("\"" + AUTHORIZATION + "\":\"****\""), manifest);
                assertFalse(manifest.contains(SECRET), manifest);
            }
            assertTrue(manifests.getFirst().contains("\"x-v\":\"v-spec\""), manifests::getFirst);
            assertTrue(manifests.getFirst().contains("\"x-both\":\"spec-spec,node-one\""), manifests::getFirst);
            assertTrue(manifests.get(1).contains("\"x-v\":\"v-spec\""), () -> manifests.get(1));
            assertTrue(manifests.get(1).contains("\"x-both\":\"spec-spec,node-two\""), () -> manifests.get(1));
        }
    }

    // a null fails the step before its request, and the message shows neither the token before it nor any value
    @Test
    @Timeout(120)
    void thatANullInASpecificationHeaderFailsBeforeTheRequest() throws Exception {
        try (EngineCase engineCase = headersCase()) {
            Ending ending = engineCase.run(TWO_ITEMS.formatted("""
                    header Authorization = "Bearer ${token}${absent}\""""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertEquals("EvaluationException: The name absent in the source's headers[Authorization]"
                    + " is null: a null cannot be written into a text", chain.getLast(), chain::toString);
            assertTrue(chain.stream().noneMatch(message -> message.contains(SECRET)), chain::toString);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a request the source refuses fails the run with the request's headers in the message, the secret one masked
    @Test
    @Timeout(120)
    void thatTheValueOfASecretSpecificationHeaderIsInNoMessage() throws Exception {
        try (EngineCase engineCase = headersCase()) {
            Ending ending = engineCase.run("""
                    specification HEADERS "the specification's headers" {
                      uses api 1
                      topic "headers"
                      parameter token = setting 'token'
                      source "https://source.test" {
                        header Authorization = "Bearer ${token}"
                      }

                      get start "/refused" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertTrue(chain.stream().anyMatch(message -> message.contains(AUTHORIZATION + ": ****")), chain::toString);
            assertTrue(chain.stream().noneMatch(message -> message.contains(SECRET)), chain::toString);
            assertEquals(List.of(REFUSED, REFUSED, REFUSED), engineCase.source().lines());
            assertEquals(List.of("Bearer " + SECRET), sent(engineCase, "/refused", AUTHORIZATION), "the source gets the secret");
        }
    }

    // the worker's header is a value, sent as written, ${...} too, when the specification has no header
    @Test
    @Timeout(120)
    void thatAHeaderGivenToTheWorkerIsSentAsWritten() throws Exception {
        try (EngineCase engineCase = headersCase()) {
            engineCase.settings().header(WORKER_HEADER, "w-${kind}");
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(TWO_ITEMS.formatted("")).status());

            assertEquals(REQUESTS, engineCase.source().lines());
            for (Received request : engineCase.source().requests()) {
                assertEquals(List.of("w-${kind}"), values(request, WORKER_HEADER), request::toString);
            }
            List<String> manifests = manifests(engineCase);
            assertEquals(2, manifests.size(), manifests::toString);
            assertTrue(manifests.stream().allMatch(line -> line.contains("\"" + WORKER_HEADER + "\":\"w-${kind}\"")), manifests::toString);
        }
    }

    // the specification's headers and the worker's are not merged: with the specification's, the worker's is not sent
    @Test
    @Timeout(120)
    void thatAHeaderGivenToTheWorkerIsNotSentBesideTheSpecifications() throws Exception {
        try (EngineCase engineCase = headersCase()) {
            engineCase.settings().header(WORKER_HEADER, "w");
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(TWO_ITEMS.formatted("""
                    header x-v = "v-${kind}\"""")).status());

            for (Received request : engineCase.source().requests()) {
                assertNull(request.header(WORKER_HEADER), request::toString);
            }
            assertEquals(List.of("v-spec"), sent(engineCase, "/item/one", X_V));
            List<String> manifests = manifests(engineCase);
            assertEquals(2, manifests.size(), manifests::toString);
            assertTrue(manifests.stream().noneMatch(line -> line.contains(WORKER_HEADER)), manifests::toString);
            assertTrue(manifests.getFirst().contains("\"x-v\":\"v-spec\""), manifests::getFirst);
        }
    }
}
