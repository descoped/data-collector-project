package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins (plan row 0.5a) on the code as it is, written as text (EngineCase) against the scripted source:
 * - which expression method each call site uses (ExpressionPinsTest pins the methods themselves): the URL, a
 *   function's header and a content key replace every ${} and keep the text around it; a null value in a template
 *   fails the step (TemplateNullTest); a query's text is no longer a template (CompiledQueriesTest); a header of the
 *   specification is a template too (SpecificationHeadersTest); the manifest records the headers as sent. That a
 *   position's template keeps only the value of its first ${} the text cannot say: that pin is in
 *   OldEngineOnlyPinsTest;
 * - how variables overlay (N4): the specification's variables, evaluated when the run starts, are the variables of the
 *   run's first context, and a value a node's context has wins over them, at every node and at the start of a
 *   paginate too, which no longer lays the specification's variables over its context;
 * - the limit of a specification's text, which limits the run.
 */
@ExtendWith(TestServerExtension.class)
class ExpressionCallSitePinsTest {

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
        engineCase.source().script(ExpressionCallSitePinsTest::pins);
        return engineCase;
    }

    @Test
    @Timeout(120)
    void thatEachCallSiteUsesItsExpressionMethod() throws Exception {
        try (EngineCase engineCase = pinsCase(testServer)) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification PINS "call sites" {
                      topic "pins"
                      header x-pin = "${a}-${a}"

                      var a      = "A"
                      var first  = "1"
                      var second = "2"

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

    // at a node the context wins: the argument of the call, not the specification's value
    @Test
    @Timeout(120)
    void thatAtANodeTheContextWinsOverTheSpecification() throws Exception {
        try (EngineCase engineCase = pinsCase(testServer)) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification PINS "join" {
                      topic "pins"
                      var v = "spec"

                      get start "https://source.test/start" {
                        call target(v = ${'input'})
                      }

                      get target "https://source.test/join/${v}" {
                      }
                    }
                    """).status());
            assertEquals(List.of("GET /start", "GET /join/input"), engineCase.source().lines());
        }
    }

    // at the start of a paginate the context wins too: the argument of the call, not the specification's value
    // (before, the paginate's start laid the specification's evaluated variables over its context, and the request was
    // /merge/spec)
    @Test
    @Timeout(120)
    void thatAtAPaginateStartTheContextWins() throws Exception {
        try (EngineCase engineCase = pinsCase(testServer)) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification PINS "merge" {
                      topic "pins"
                      var v     = "spec"
                      var start = "0"

                      get start "https://source.test/start" {
                        call loop(v = ${'input'})
                      }

                      paginate loop {
                        cursor fromPage = start
                        until next is null
                        call page()
                      }

                      get page "https://source.test/merge/${v}" {
                        next next = jq '.next'
                      }
                    }
                    """).status());
            assertEquals(List.of("GET /start", "GET /merge/input"), engineCase.source().lines());
        }
    }

    // the limit of a specification's text limits the run as the worker's stopAtNumberOfIterations does: sample-items'
    // pages hold 2, 1 and 0 items, and 3 ends the stream before the first item of page 1. The text is
    // RecordedSourceTest's specification with a limit
    @Test
    @Timeout(120)
    void thatTheLimitOfTheTextLimitsTheRun() throws Exception {
        try (EngineCase engineCase = RecordedSourceTest.recordedCase(testServer)) {
            assertEquals(Status.COMPLETED, engineCase.run(RecordedSourceTest.text(3)).status());

            assertEquals(List.of("1001", "1002"), engineCase.positions("sample-items"));
            assertEquals(List.of("GET /api/items?page=0&size=2", "GET /api/items?page=1&size=2"),
                    RecordedSource.requests(RecordedSourceTest.RECORDING));
        }
    }
}
