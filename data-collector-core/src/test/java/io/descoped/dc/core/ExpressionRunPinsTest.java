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
 * argument put into a text body, so the source sees its value exactly. The arguments of a paginate's page call
 * (section 5, C21, H2c) are pinned in PaginationPinsTest.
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

    // G5, G6, G16, inventory question 1: an expression's value keeps its type and is written into the text as its
    // text: 7 / 2 is 3 (whole numbers), 2.5 * 2 is written 5 (never 5.0) and 1.5 + 1 is 2.5; two texts compare as
    // texts ('10' is below '9'), two numbers as numbers, and a boolean is written true or false. ENV of a key that is
    // not configured is null; a call the sandbox does not allow (a method of Object, a class of java.lang) is null
    // too, and null fails the text
    static Stream<Arguments> values() {
        return Stream.of(
                Arguments.of("${1 + 2}", "3"),
                Arguments.of("${7 / 2}", "3"),
                Arguments.of("${'10' > '9'}", "false"),
                Arguments.of("${10 > 9}", "true"),
                Arguments.of("${2.5 * 2}", "5"),
                Arguments.of("${1.5 + 1}", "2.5"),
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

    // N5a: an expression that reads a variable nobody sets refuses the worker, at the place that reads it; before, it
    // failed the item, and the run, with JEXL's message. Nothing is asked
    @Test
    @Timeout(60)
    void thatAnExpressionThatReadsAVariableNobodySetsRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("${nobody}");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("variable.unset list#0.0:arguments[v] (expression): The variable"
                    + " nobody is read by the argument v of the call of send"), refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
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
    // expression; its address is the call's argument (B1)
    @Test
    @Timeout(60)
    void thatAnExpressionTheSandboxRefusesAtCompileRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("${new('java.io.File', '/tmp')}");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("expression.syntax list#0.0:arguments[v] (expression): The expression ${new('java.io.File', '/tmp')} does not parse: create instance error"),
                    refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

}
