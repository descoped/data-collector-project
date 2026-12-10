package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins (plan row 0.5a) on the code as it is, written as text (EngineCase) against the scripted source:
 * - how each call site fills its text (ValuesTest pins the rules themselves): the URL, a function's header and a
 *   content key replace every ${} and keep the text around it; a null value in a template fails the step
 *   (TemplateNullTest); a query's text is no longer a template (CompiledQueriesTest); a header of the
 *   specification is a template too, as SpecificationHeadersTest shows; the manifest records the headers as sent.
 * - how variables overlay (N4): the specification's variables, evaluated when the run starts, are the variables of the
 *   start function, and a value a step sets wins over them in the steps after it, also at the start of a feed.
 */
@ExtendWith(TestServerExtension.class)
class CallSitePinsTest {

    static final String MANIFEST = "manifest.json";

    @Inject
    TestServer testServer;

    // /items/1-2 answers two items, /merge/... a page whose next is null, anything else an empty object
    static Answer pins(Received request) {
        if (request.path().startsWith("/items/")) {
            return Answer.json("""
                    {"items": [{"id": "1001"}, {"id": "1002"}]}""");
        }
        return Answer.json(request.path().startsWith("/merge/") ? "{\"next\": null}" : "{}");
    }

    static EngineCase pinsCase(TestServer testServer) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(CallSitePinsTest::pins);
        return engineCase;
    }

    @Test
    @Timeout(120)
    void thatEachCallSiteFillsItsText() throws Exception {
        try (EngineCase engineCase = pinsCase(testServer)) {
            assertEquals(WorkerStatus.COMPLETED, engineCase.run("""
                    specification PINS "call sites" {
                      uses api 1, jq 1
                      topic "pins"
                      source "https://source.test" {
                        header x-pin = "${a}-${a}"
                      }

                      parameter a      = "A"
                      parameter first  = "1"
                      parameter second = "2"

                      get items "https://source.test/items/${first}-${second}" {
                        header x-node = "${a}-${a}"
                        items jq '.items[]' key jq '.id' {
                          store "key-${a}"
                        }
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /items/1-2"), engineCase.source().lines(), "the URL: every ${} replaced");
            Received request = engineCase.source().requests().getFirst();
            assertEquals("A-A", request.header("x-node"), "a function's header: every ${} replaced, text kept");
            assertEquals("A-A", request.header("x-pin"), "a specification's header: every ${} replaced, text kept");
            List<Message> messages = engineCase.messages("pins");
            assertEquals(List.of("1001", "1002"), messages.stream().map(Message::position).toList());
            for (Message message : messages) {
                assertEquals(List.of("key-A", MANIFEST), List.copyOf(message.contents().keySet()),
                        "the content key: every ${} replaced, text kept");
                String manifest = message.text(MANIFEST);
                assertTrue(manifest.contains("\"x-node\":\"A-A\"") && manifest.contains("\"x-pin\":\"A-A\""),
                        () -> "the manifest records the headers as sent: " + manifest);
            }
        }
    }

    // one name is one value: a function cannot take a parameter of the name of a parameter of the specification, so
    // the specification is refused and nothing is asked (before, the argument of the call hid the specification's
    // value in the called function)
    @Test
    @Timeout(120)
    void thatAFunctionCannotTakeTheNameOfAParameterOfTheSpecification() {
        try (EngineCase engineCase = pinsCase(testServer)) {
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.run("""
                    specification PINS "join" {
                      uses api 1, jq 1
                      topic "pins"
                      parameter v = "spec"

                      get start "https://source.test/start" {
                        call target(v = jq '"input"')
                      }

                      get target(v) "https://source.test/join/${v}" {
                      }
                    }
                    """));
            assertEquals(List.of(ModelCheckCodes.NAME_TAKEN),
                    refused.diagnostics().stream().map(Diagnostic::code).toList());
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // the start of a feed sees the feed's parameter, the argument of the call, and the specification's parameters
    // (before, the start of a paginate laid the specification's evaluated variables over its context)
    @Test
    @Timeout(120)
    void thatAFeedsStartSeesItsParametersAndTheSpecifications() throws Exception {
        try (EngineCase engineCase = pinsCase(testServer)) {
            assertEquals(WorkerStatus.COMPLETED, engineCase.run("""
                    specification PINS "merge" {
                      uses api 1, jq 1
                      topic "pins"
                      parameter start = "0"

                      get start "https://source.test/start" {
                        call loop(v = jq '"input"')
                      }

                      feed loop(v) "https://source.test/merge/${v}?page=${fromPage}" {
                        start fromPage = "${start}"
                        next fromPage = jq '.next'
                      }
                    }
                    """).status());
            assertEquals(List.of("GET /start", "GET /merge/input?page=0"), engineCase.source().lines());
        }
    }
}
