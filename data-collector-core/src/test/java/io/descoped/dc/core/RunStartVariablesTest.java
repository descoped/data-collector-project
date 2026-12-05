package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.executor.PageMark;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The specification's variables are evaluated once, when the run starts, in the written order, and the evaluated
 * values are the variables of the run's first context; a variable given to the worker is a value that is never
 * evaluated and wins over the specification's. Each test is the text of a specification (EngineCase) against the
 * scripted source, which answers /items-w and /first with two items, 1001 and 1002, and anything else with no items.
 */
@ExtendWith(TestServerExtension.class)
class RunStartVariablesTest {

    static final String TOPIC = "variables";
    static final String SECRET = "s3cr3t";
    static final String FAILED_AT_THE_START = "The specification's variable 'bad' could not be evaluated when the run started";

    @Inject
    TestServer testServer;

    static EngineCase variablesCase(TestServer testServer) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(RunStartVariablesTest::answer);
        engineCase.settings().configure("spec.token", SECRET);
        return engineCase;
    }

    static Answer answer(Received request) {
        return "/items-w".equals(request.path()) || "/first".equals(request.path())
                ? Answer.json("""
                {"items": [{"id": "1001"}, {"id": "1002"}]}""")
                : Answer.json("""
                {"items": []}""");
    }

    // the start function is a GET, before any feed: its URL has the evaluated values, and b reads a, written before
    // it, as its evaluated value, the number 11 (before, the GET had the raw texts, and only the start of a paginate
    // evaluated the variables, each over the raw texts of the others)
    @Test
    @Timeout(120)
    void thatAStepBeforeAnyFeedSeesTheEvaluatedValuesAndALaterVariableReadsAnEarlierOne() throws Exception {
        try (EngineCase engineCase = variablesCase(testServer)) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification VARIABLES "evaluated at the start" {
                      topic "variables"
                      var pageSize = "10"
                      var a        = ${cast.toLong(pageSize) + 1}
                      var b        = ${a * 2}

                      get start "https://source.test/start/${a}/${b}" {
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /start/11/22"), engineCase.source().lines());
        }
    }

    // the worker's v wins: the specification's v, which would fail, is not evaluated, and the worker's text reaches
    // the request as it is (a request header: a URL cannot carry the braces); the specification's path reads the
    // worker's kind. The header is sent so, and the manifest of each item records it so
    @Test
    @Timeout(120)
    void thatAVariableGivenToTheWorkerWinsAndIsNotEvaluated() throws Exception {
        try (EngineCase engineCase = variablesCase(testServer)) {
            engineCase.settings().variable("v", "${'worker'}").variable("kind", "w");
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification VARIABLES "worker variables" {
                      topic "variables"
                      var v    = ${undefinedName}
                      var path = ${'items-' + kind}

                      get items "https://source.test/${path}" {
                        header x-v = "${v}"
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /items-w"), engineCase.source().lines());
            assertEquals("${'worker'}", engineCase.source().requests().getFirst().header("x-v"));
            List<EngineCase.Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("1001", "1002"), messages.stream().map(EngineCase.Message::position).toList());
            assertTrue(messages.stream().allMatch(message -> message.text("manifest.json").contains("\"x-v\":\"${'worker'}\"")),
                    () -> messages.getFirst().text("manifest.json"));
        }
    }

    // N5a: a variable that reads a name nobody sets refuses the worker before the run; before, it failed the run when
    // the run started. The diagnostic names the variable and the name, and shows no value, also not the value of the
    // variable it reads
    @Test
    @Timeout(120)
    void thatAVariableThatReadsANameNobodySetsIsRefused() {
        try (EngineCase engineCase = variablesCase(testServer)) {
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification VARIABLES "a failing variable" {
                      topic "variables"
                      var secret = ${ENV.token}
                      var bad    = ${secret + undefinedName}

                      get start "https://source.test/start/${bad}" {
                      }
                    }
                    """));

            assertEquals(1, refused.diagnostics().size(), refused::getMessage);
            Diagnostic diagnostic = refused.diagnostics().getFirst();
            assertEquals("variable.unset", diagnostic.code());
            assertEquals("variables[bad]", diagnostic.field());
            assertTrue(diagnostic.message().contains("undefinedName"), diagnostic::message);
            assertFalse(CommonUtils.captureStackTrace(refused).contains(SECRET));
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a variable that casts a text that is no number: neither the failure nor its causes, which the health output
    // shows, hold the text
    @Test
    @Timeout(120)
    void thatAFailedCastAtTheStartShowsNoValue() throws Exception {
        try (EngineCase engineCase = variablesCase(testServer)) {
            Ending ending = engineCase.run("""
                    specification VARIABLES "a failing cast" {
                      topic "variables"
                      var secret = ${ENV.token}
                      var bad    = ${cast.toLong(secret)}

                      get start "https://source.test/start/${bad}" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status());
            assertEquals("EvaluationException: " + FAILED_AT_THE_START, ending.causes().getFirst());
            String stackTrace = CommonUtils.captureStackTrace(ending.failure());
            assertFalse(stackTrace.contains(SECRET));
            assertTrue(stackTrace.contains("The text is not a number of the type Long"), stackTrace);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // two feeds start in one run, the second after the first published 1001 and 1002: both start from the variable
    // as the run started (before, each paginate start evaluated the variables again). The first page of each has no
    // next; the second's page has no items, so only the first feed keeps a page, under its own name
    @Test
    @Timeout(120)
    void thatTwoFeedsStartFromTheVariablesOfTheRunsStart() throws Exception {
        try (EngineCase engineCase = variablesCase(testServer)) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification VARIABLES "two feeds" {
                      topic "variables"
                      var from = 0

                      get start "https://source.test/start" {
                        call first()
                        call second()
                      }

                      feed first "https://source.test/first?from=${fromPosition}" {
                        start fromPosition = ${from}
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPosition = jq '.next'
                      }

                      feed second "https://source.test/second?from=${fromPosition}" {
                        start fromPosition = ${from}
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPosition = jq '.next'
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /start", "GET /first?from=0", "GET /second?from=0"), engineCase.source().lines());
            assertEquals(List.of("1001", "1002"), engineCase.positions(TOPIC));
            assertEquals(List.of("first"), engineCase.positions(TOPIC + "-pages").stream()
                    .map(position -> PageMark.parse(position).feed()).toList());
        }
    }
}
