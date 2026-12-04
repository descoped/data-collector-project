package io.descoped.dc.core;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.inject.Inject;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what an expression gives in a run (inventory group G): one that reads a variable nobody set, one that
 * throws, one the sandbox refuses at the run (it gives null) and one it refuses before the run (the worker is not
 * built), arithmetic and a comparison of texts, ENV of a key that is not configured. Each expression is a call
 * argument put into a text body, so the source sees its value exactly. Section 5: the arguments of a paginate's page
 * call, with and without a response to read them from.
 */
@ExtendWith(TestServerExtension.class)
class ExpressionRunPinsTest {

    static final String PAGE = "GET /items";
    static final String NULL_IN_TEXT = "EvaluationException: The expression ${v} in text is null: a null cannot be written into a text";

    static final String SPECIFICATION = """
            specification expressions "expressions" {
              topic "expressions"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  call send(v = %s)
                  store item
                }
              }

              post send "https://source.test/send" {
                body text "[${v}]"
              }
            }
            """;

    @Inject
    TestServer testServer;

    EngineCase engineCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> "/items".equals(request.path())
                ? Answer.json("""
                {"items": [{"id": "1"}]}""") : Answer.json("{}"));
        return engineCase;
    }

    // G5, G6, G16, inventory question 1: an expression's value is its text: 7 / 2 is 3 (whole numbers), and two
    // texts compare as texts ('10' is below '9'). ENV of a key that is not configured is null; a call the sandbox
    // does not allow (a method of Object, a class of java.lang) is null too, and null fails the text
    static Stream<Arguments> values() {
        return Stream.of(
                Arguments.of("${1 + 2}", "3"),
                Arguments.of("${7 / 2}", "3"),
                Arguments.of("${'10' > '9'}", "false"),
                Arguments.of("${ENV.nothing}", null),
                Arguments.of("${''.getClass().getName()}", null),
                Arguments.of("${java.lang.System.getenv()}", null));
    }

    @ParameterizedTest
    @MethodSource("values")
    @Timeout(60)
    void thatAnExpressionGivesItsTextOrNull(String expression, String value) throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SPECIFICATION.formatted(expression));

            if (value == null) {
                assertEquals(Status.FAILED, ending.status());
                assertEquals(List.of(NULL_IN_TEXT), ending.causes());
                assertEquals(List.of(PAGE), engineCase.source().lines());
            } else {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                assertEquals("[" + value + "]", engineCase.source().requests().get(1).bodyText());
            }
        }
    }

    // an expression that reads a variable nobody set fails the item, and the run, with JEXL's message (not as a
    // null); the request it was for is not sent
    @Test
    @Timeout(60)
    void thatAnExpressionThatReadsAVariableNobodySetFailsTheRun() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SPECIFICATION.formatted("${nobody}"));

            assertEquals(Status.FAILED, ending.status());
            List<String> causes = ending.causes();
            assertEquals(1, causes.size(), causes::toString);
            assertTrue(causes.getFirst().startsWith("Variable: ") && causes.getFirst().endsWith(" variable 'nobody' is undefined"), causes::toString);
            assertEquals(List.of(PAGE), engineCase.source().lines());
        }
    }

    // an expression that throws fails the item, and the run, with the cause
    @Test
    @Timeout(60)
    void thatAnExpressionThatThrowsFailsTheRun() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SPECIFICATION.formatted("${cast.toLong('x')}"));

            assertEquals(Status.FAILED, ending.status());
            List<String> causes = ending.causes();
            assertEquals(2, causes.size(), causes::toString);
            assertTrue(causes.get(0).startsWith("JexlException: ") && causes.get(0).endsWith(" JEXL error : toLong"), causes::toString);
            assertEquals("NumberFormatException: The text is not a number of the type Long", causes.get(1));
            assertEquals(List.of(PAGE), engineCase.source().lines());
        }
    }

    // G16, J5: what the sandbox refuses when the expression is compiled, a new instance, refuses the worker: the text
    // passes the reader and the checks, the worker is not built, and nothing is asked. The diagnostic shows the
    // expression
    @Test
    @Timeout(60)
    void thatAnExpressionTheSandboxRefusesAtCompileRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("${new('java.io.File', '/tmp')}");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("expression.syntax list#1.0:inputVariables[v] (expression): The expression ${new('java.io.File', '/tmp')} does not parse: create instance error"),
                    refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // section 5, C21, H2c: the arguments of a paginate's page call are read from the response of the function that
    // called the paginate. A paginate that is the start function has no such response: the argument is not set, and
    // the first page fails on it before its request, as a variable nobody set
    @Test
    @Timeout(60)
    void thatAPageCallArgumentOfAPaginateThatStartsTheRunIsNotSet() throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run("""
                    specification expressions "a page call with an argument" {
                      topic "expressions"
                      var next = "0"

                      paginate loop {
                        cursor p = next
                        until next is null
                        read-ahead 1
                        call page(x = jq '.y')
                      }

                      get page "https://source.test/items?page=${p}&x=${x}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status());
            List<String> causes = ending.causes();
            assertEquals(2, causes.size(), causes::toString);
            assertTrue(causes.get(0).startsWith("CompletionException: ") && causes.get(0).endsWith(" variable 'x' is undefined"), causes::toString);
            assertTrue(causes.get(1).startsWith("Variable: ") && causes.get(1).endsWith(" variable 'x' is undefined"), causes::toString);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // section 5, C21: a paginate called from a GET reads its page call's arguments from the GET's response
    @Test
    @Timeout(60)
    void thatAPageCallArgumentIsReadFromTheResponseOfTheFunctionThatCalledThePaginate() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "/start".equals(request.path())
                    ? Answer.json("""
                    {"y": "Y"}""") : Answer.json("""
                    {"items": [{"id": "1"}]}"""));
            Ending ending = engineCase.run("""
                    specification expressions "a page call with an argument" {
                      topic "expressions"
                      var next = "0"

                      get start "https://source.test/start" {
                        call loop()
                      }

                      paginate loop {
                        cursor p = next
                        until next is null
                        read-ahead 1
                        call page(x = jq '.y')
                      }

                      get page "https://source.test/items?page=${p}&x=${x}" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /start", "GET /items?page=0&x=Y"), engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions("expressions"));
        }
    }
}
