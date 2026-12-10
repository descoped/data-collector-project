package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of what a step reads after a call (group H of the engine inventory, and X12 of its odd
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

    // H3b, X12: a step after a call reads its own function's response, not the called function's: c's argument is
    // read from start's response
    @Test
    @Timeout(120)
    void thatAStepAfterACallReadsItsOwnFunctionsResponse() throws Exception {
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
                      uses api 1, jq 1
                      topic "variables"

                      get start "https://source.test/start" {
                        call b()
                        call c(x = jq '.x')
                      }

                      get b "https://source.test/b" {
                      }

                      get c(x) "https://source.test/c/${x}" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get(START, "/b", "/c/from-start"),
                    engineCase.source().lines());
        }
    }

    // H3b, X12: items after a call split their own function's response, not the called function's
    @Test
    @Timeout(120)
    void thatItemsAfterACallSplitTheirOwnFunctionsResponse() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(LIST.equals(request.path()) ? """
                    {"items": [{"id": "1"}, {"id": "2"}]}""" : """
                    {"items": [{"id": "8"}, {"id": "9"}]}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "items after a call" {
                      uses api 1, jq 1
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

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get(LIST, "/other"), engineCase.source().lines());
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("1", "2"), messages.stream().map(Message::position).toList());
            assertEquals("{\"id\":\"1\"}", messages.getFirst().text("item"));
        }
    }

    // H3b, X12: in a page, the items and the next after a call read the page's own response: pages 0 and 1 are
    // written, and page 1 has no next
    @Test
    @Timeout(120)
    void thatAPageWithACallBeforeItsItemsPagesOnItsOwnResponse() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(!"/items".equals(request.path()) ? """
                    {"items": [{"id": "8"}, {"id": "9"}]}""" : "0".equals(request.query("page")) ? """
                    {"items": [{"id": "1"}, {"id": "2"}], "next": "1"}""" : """
                    {"items": [{"id": "3"}]}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "a page with a call first" {
                      uses api 1, jq 1
                      topic "variables"
                      parameter nextPage = "0"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        call other()
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }

                      get other "https://source.test/other" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get("/items?page=0", "/items?page=1", "/other", "/other"),
                    engineCase.source().lines().stream().sorted().toList());
            assertEquals(List.of("1", "2", "3"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
        }
    }

    // H3a: a call gives nothing back, neither what the called function sets for its own calls nor its arguments: b
    // reads v and name as the run started
    @Test
    @Timeout(120)
    void thatACalledFunctionGivesNothingBack() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(START.equals(request.path()) ? """
                    {"name": "n1"}""" : """
                    {"v": "from-a"}"""));
            Ending ending = engineCase.run("""
                    specification VARIABLES "given back" {
                      uses api 1, jq 1
                      topic "variables"
                      parameter v = "unset"
                      parameter name = "unset"

                      get start "https://source.test/start" {
                        call a(n = jq '.name')
                        call b()
                      }

                      get a(n) "https://source.test/a/${n}" {
                        call d(w = jq '.v')
                      }

                      get b "https://source.test/b/${v}/${name}" {
                      }

                      get d(w) "https://source.test/d/${w}" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get(START, "/a/n1", "/d/from-a", "/b/unset/unset"),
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
                      uses api 1, jq 1
                      topic "variables"
                      parameter v = "unset"

                      get start "https://source.test/start" {
                        each jq '.parts[]' {
                          call a(n = jq '.name')
                          call b()
                        }
                        call c()
                      }

                      get a(n) "https://source.test/a/${n}" {
                        call d(w = jq '.v')
                      }

                      get b "https://source.test/b/${v}" {
                      }

                      get c "https://source.test/c/${v}" {
                      }

                      get d(w) "https://source.test/d/${w}" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(get(START, "/a/p1", "/d/from-a", "/b/unset", "/c/unset"), engineCase.source().lines());
        }
    }
}
