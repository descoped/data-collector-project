package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.ParameterException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The specification's parameters are filled in once, when the run starts, in the written order, and their values are
 * the variables of the run's first context; a value given to the worker is never filled in and wins over the
 * specification's. Each test is the text of a specification (EngineCase) against the
 * scripted source, which answers /items-w and /first with two items, 1001 and 1002, and anything else with no items.
 */
class RunStartVariablesTest {

    // the store whose rule decides what a topic name is: the rawdata store takes the names its client takes
    private static final ContentStore STORE = ContentStoreProvider.open("rawdata",
            Map.of("rawdata.client.provider", "discard"));

    static final String TOPIC = "variables";
    static final String SECRET = "s3cr3t";
    static final String FAILED_AT_THE_START = "The default of the specification's parameter 'bad' could not be "
            + "evaluated";

    static EngineCase variablesCase() {
        EngineCase engineCase = EngineCase.of();
        engineCase.source().script(RunStartVariablesTest::answer);
        engineCase.settings().configure("data.collector.settings.token", SECRET);
        return engineCase;
    }

    static Answer answer(Received request) {
        return Answer.json("/items-w".equals(request.path()) || "/first".equals(request.path())
                ? """
                {"items": [{"id": "1001"}, {"id": "1002"}]}"""
                : """
                {"items": []}""");
    }

    // the start function is a GET, before any feed: its URL has the filled-in values, and b reads a, written before
    // it, as its filled-in value (before, the GET had the raw texts, and only the start of a paginate evaluated the
    // variables, each over the raw texts of the others)
    @Test
    @Timeout(120)
    void thatAStepBeforeAnyFeedSeesTheEvaluatedValuesAndALaterVariableReadsAnEarlierOne() throws Exception {
        try (EngineCase engineCase = variablesCase()) {
            assertEquals(RunStatus.COMPLETED, engineCase.run("""
                    specification VARIABLES "evaluated at the start" {
                      uses api 1
                      topic "variables"
                      parameter pageSize = 10
                      parameter a        = "${pageSize}1"
                      parameter b        = "${a}-${pageSize}"

                      get start "https://source.test/start/${a}/${b}" {
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /start/101/101-10"), engineCase.source().lines());
        }
    }

    // the task's v wins: the specification's default of v, which would fail, is not filled in, and the given text
    // reaches the request as it is (a request header: a URL cannot carry the braces); the default of path reads the
    // given kind. The header is sent so, and the manifest of each item records it so
    @Test
    @Timeout(120)
    void thatAParameterATaskGivesWinsAndIsNotEvaluated() throws Exception {
        try (EngineCase engineCase = variablesCase()) {
            engineCase.settings().parameter("v", "${worker}").parameter("kind", "w");
            assertEquals(RunStatus.COMPLETED, engineCase.run("""
                    specification VARIABLES "worker variables" {
                      uses api 1, jq 1
                      topic "variables"
                      parameter kind = "k"
                      parameter v    = "${undefinedName}"
                      parameter path = "items-${kind}"

                      get items "https://source.test/${path}" {
                        header x-v = "${v}"
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /items-w"), engineCase.source().lines());
            assertEquals("${worker}", engineCase.source().requests().getFirst().header("x-v"));
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("1001", "1002"), messages.stream().map(Message::position).toList());
            assertTrue(messages.stream().allMatch(message -> message.text("manifest.json").contains("\"x-v\":\"${worker}\"")),
                    () -> messages.getFirst().text("manifest.json"));
        }
    }

    // N5a: a variable that reads a name nobody sets refuses the worker before the run; before, it failed the run when
    // the run started. The diagnostic names the variable and the name, and shows no value, also not the value of the
    // variable it reads
    @Test
    @Timeout(120)
    void thatAVariableThatReadsANameNobodySetsIsRefused() {
        try (EngineCase engineCase = variablesCase()) {
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification VARIABLES "a failing variable" {
                      uses api 1
                      topic "variables"
                      parameter secret = setting 'token'
                      parameter bad    = "${secret}${undefinedName}"

                      get start "https://source.test/start/${bad}" {
                      }
                    }
                    """));

            assertEquals(1, refused.diagnostics().size(), refused::getMessage);
            Diagnostic diagnostic = refused.diagnostics().getFirst();
            assertEquals("variable.unset", diagnostic.code());
            assertEquals("parameters[bad]", diagnostic.field());
            assertTrue(diagnostic.message().contains("undefinedName"), diagnostic::message);
            assertFalse(CommonUtils.captureStackTrace(refused).contains(SECRET));
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a parameter whose default cannot be filled in, as it reads a setting that is not set: the build fails, before
    // any topic is opened or request sent, and neither the failure nor its causes hold a value (before, the run failed
    // when it started)
    @Test
    @Timeout(120)
    void thatADefaultThatCannotBeFilledInShowsNoValue() {
        try (EngineCase engineCase = variablesCase()) {
            ParameterException failed = assertThrows(ParameterException.class, () -> engineCase.run("""
                    specification VARIABLES "a failing default" {
                      uses api 1
                      topic "variables"
                      parameter secret = setting 'token'
                      parameter absent = setting 'absent'
                      parameter bad    = "${secret}${absent}"

                      get start "https://source.test/start/${bad}" {
                      }
                    }
                    """));

            assertEquals(FAILED_AT_THE_START, failed.getMessage());
            String stackTrace = CommonUtils.captureStackTrace(failed);
            assertFalse(stackTrace.contains(SECRET));
            assertTrue(stackTrace.contains("The name absent in parameters[bad] is null"), stackTrace);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // the topic a task's values fill in, found without building a worker: a value that makes it no topic name, and a
    // default of null in it, are faults of the parameters, and neither message shows the value
    @Test
    void thatTheTopicIsFilledInAndCheckedWithoutAWorker() {
        String text = """
                specification TOPICS "a topic of a parameter" {
                  uses api 1
                  topic "events-${event}"
                  parameter event = "utkast"
                  parameter none  = setting 'none'

                  get start "https://source.test/start" {
                  }
                }
                """;
        assertEquals("events-utkast", Worker.topic(EngineCase.read(text), Map.of(), Map.of(), STORE));
        assertEquals("events-fastsatt", Worker.topic(EngineCase.read(text), Map.of("event", "fastsatt"), Map.of(), STORE));

        Specification model = EngineCase.read(text);
        Map<String, String> notATopic = Map.of("event", "a/b");
        ParameterException invalid = assertThrows(ParameterException.class,
                () -> Worker.topic(model, notATopic, Map.of(), STORE));
        assertTrue(invalid.getMessage().startsWith("The topic, filled in with the values of the parameters, is not a"
                + " topic name"), invalid.getMessage());
        assertFalse(invalid.getMessage().contains("a/b"), invalid.getMessage());

        Specification unset = EngineCase.read(text.replace("${event}", "${none}"));
        ParameterException nothing = assertThrows(ParameterException.class,
                () -> Worker.topic(unset, Map.of(), Map.of(), STORE));
        assertEquals("The name none in topic is null: a null cannot be written into a string",
                nothing.getMessage());
    }

    // a run also writes the topic's page topic ("-pages" more), which is held to the same rule: a topic of 95 to 100
    // characters was accepted and every run of it failed (dup-2)
    @Test
    void thatATopicWhoseRunNeedsAPageTopicThatIsNotANameIsRefused() {
        String text = """
                specification LONG "a long topic" {
                  uses api 1

                  topic "${name}"
                  parameter name = "x"

                  get start "https://source.test/start" {
                  }
                }
                """;
        Specification model = EngineCase.read(text);

        assertEquals("a".repeat(94), Worker.topic(model, Map.of("name", "a".repeat(94)), Map.of(), STORE));
        ParameterException tooLong = assertThrows(ParameterException.class,
                () -> Worker.topic(model, Map.of("name", "a".repeat(95)), Map.of(), STORE));
        assertTrue(tooLong.getMessage().contains("page topic"), tooLong.getMessage());
    }

    // two feeds start in one run, the second after the first published 1001 and 1002: both start from the variable
    // as the run started (before, each paginate start evaluated the variables again). The first page of each has no
    // next; the second's page has no items, so only the first feed keeps a page, under its own name
    @Test
    @Timeout(120)
    void thatTwoFeedsStartFromTheVariablesOfTheRunsStart() throws Exception {
        try (EngineCase engineCase = variablesCase()) {
            assertEquals(RunStatus.COMPLETED, engineCase.run("""
                    specification VARIABLES "two feeds" {
                      uses api 1, jq 1
                      topic "variables"
                      parameter from = 0

                      get start "https://source.test/start" {
                        call first()
                        call second()
                      }

                      feed first "https://source.test/first?from=${fromPosition}" {
                        start fromPosition = "${from}"
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPosition = jq '.next'
                      }

                      feed second "https://source.test/second?from=${fromPosition}" {
                        start fromPosition = "${from}"
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPosition = jq '.next'
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /start", "GET /first?from=0", "GET /second?from=0"), engineCase.source().lines());
            assertEquals(List.of("1001", "1002"), engineCase.positions(TOPIC));
            assertEquals(List.of("first"), PageRecords.pages(engineCase.store(), TOPIC).stream()
                    .map(mark -> mark.get("function").asText()).toList());
        }
    }
}
