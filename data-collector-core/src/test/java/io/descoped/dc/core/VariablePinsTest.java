package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of what a step of today's engine reads after a call (group H of the engine inventory, and X12 of its odd
 * behaviours), written as text on EngineCase. Each pins what the engine does, also where that looks wrong; a test of
 * an odd behaviour carries the tag "odd" and names its id.
 */
@ExtendWith(TestServerExtension.class)
class VariablePinsTest {

    static final String TOPIC = "variables";
    static final String GET = "GET";
    static final String START = "/start";

    static final String LIST = "/list";

    @Inject
    TestServer testServer;

    static List<String> get(String... targets) {
        return Arrays.stream(targets).map(target -> GET + " " + target).toList();
    }

    // H3b, X12: a step after a call reads the called function's response, not its own function's: c's argument is
    // read from b's response. On the engine that runs the model (X12 in docs/new-engine.md), from start's own
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStepAfterACallReadsTheCalledFunctionsResponse() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case START -> Answer.json("""
                        {"x": "from-start"}""");
                case "/b" -> Answer.json("""
                        {"x": "from-b"}""");
                default -> Answer.json("{}");
            });
            Ending ending = engineCase.run("""
                    specification VARIABLES "after a call" {
                      topic "variables"

                      get start "https://source.test/start" {
                        call b()
                        call c(x = jq '.x')
                      }

                      get b "https://source.test/b" {
                      }

                      get c "https://source.test/c/${x}" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(START, "/b", EngineCase.onTheModelEngine() ? "/c/from-start" : "/c/from-b"),
                    engineCase.source().lines());
        }
    }

    // H3b, X12: a call before the items makes the items split the called function's response. On the engine that
    // runs the model (X12 in docs/new-engine.md), they split the list's own
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatItemsAfterACallSplitTheCalledFunctionsResponse() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(LIST.equals(request.path()) ? """
                    {"items": [{"id": "1"}, {"id": "2"}]}""" : """
                    {"items": [{"id": "8"}, {"id": "9"}]}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "items after a call" {
                      topic "variables"

                      get list "https://source.test/list" {
                        call other()
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }

                      get other "https://source.test/other" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(LIST, "/other"), engineCase.source().lines());
            List<Message> messages = engineCase.messages(TOPIC);
            String first = EngineCase.onTheModelEngine() ? "1" : "8";
            assertEquals(EngineCase.onTheModelEngine() ? List.of("1", "2") : List.of("8", "9"),
                    messages.stream().map(Message::position).toList());
            assertEquals("{\"id\":\"" + first + "\"}", messages.getFirst().text("item"));
        }
    }

    // H3b, X12: in a page, a call before the items makes the items and the next read the called function's
    // response: the other function's items are published, and its missing next ends the paginate after one page.
    // On the engine that runs the model (X12 in docs/new-engine.md), the page reads its own response: pages 0 and 1
    // are written, and page 1 has no next
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAPageWithACallBeforeItsItemsPagesOnTheCalledFunctionsResponse() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(!"/items".equals(request.path()) ? """
                    {"items": [{"id": "8"}, {"id": "9"}]}""" : "0".equals(request.query("page")) ? """
                    {"items": [{"id": "1"}, {"id": "2"}], "next": "1"}""" : """
                    {"items": [{"id": "3"}]}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "a page with a call first" {
                      topic "variables"
                      var nextPage = "0"

                      paginate loop {
                        cursor fromPage = nextPage
                        until nextPage is null
                        read-ahead 1
                        keep-pages
                        call page()
                      }

                      get page "https://source.test/items?page=${fromPage}" {
                        call other()
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next nextPage = jq '.next'
                      }

                      get other "https://source.test/other" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            if (EngineCase.onTheModelEngine()) {
                assertEquals(get("/items?page=0", "/items?page=1", "/other", "/other"),
                        engineCase.source().lines().stream().sorted().toList());
                assertEquals(List.of("1", "2", "3"), engineCase.positions(TOPIC));
                assertEquals(List.of("0", "1"), engineCase.positions(TOPIC + "-pages"));
                return;
            }
            assertEquals(get("/items?page=0", "/other"), engineCase.source().lines());
            assertEquals(List.of("8", "9"), engineCase.positions(TOPIC));
            assertEquals(List.of("0"), engineCase.positions(TOPIC + "-pages"));
        }
    }

    // H3a: a called function gives back its next values, never its arguments: b reads a's next v, and name as the
    // run started. On the engine that runs the model (H3a in docs/new-engine.md), a call gives nothing back
    @Test
    @Timeout(120)
    void thatACalledFunctionGivesBackItsNextValuesAndNotItsArguments() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(START.equals(request.path()) ? """
                    {"name": "n1"}""" : """
                    {"v": "from-a"}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "given back" {
                      topic "variables"
                      var v = "unset"
                      var name = "unset"

                      get start "https://source.test/start" {
                        call a(name = jq '.name')
                        call b()
                      }

                      get a "https://source.test/a/${name}" {
                        next v = jq '.v'
                      }

                      get b "https://source.test/b/${v}/${name}" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(START, "/a/n1", EngineCase.onTheModelEngine() ? "/b/unset/unset" : "/b/from-a/unset"),
                    engineCase.source().lines());
        }
    }

    // H5: each step in an each starts from the each's input: what a call in it gives back is seen neither by the
    // next step in the each nor after the each
    @Test
    @Timeout(120)
    void thatWhatAStepInAnEachGivesBackIsNotSeenAfterIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(START.equals(request.path()) ? """
                    {"parts": [{"name": "p1"}]}""" : """
                    {"v": "from-a"}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "each" {
                      topic "variables"
                      var v = "unset"

                      get start "https://source.test/start" {
                        each jq '.parts[]' {
                          call a(name = jq '.name')
                          call b()
                        }
                        call c()
                      }

                      get a "https://source.test/a/${name}" {
                        next v = jq '.v'
                      }

                      get b "https://source.test/b/${v}" {
                      }

                      get c "https://source.test/c/${v}" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(START, "/a/p1", "/b/unset", "/c/unset"), engineCase.source().lines());
        }
    }
}
