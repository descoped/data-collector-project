package io.descoped.dc.core.el;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.context.ExecutionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pin: what the expression language does with every shape a call site passes it, so it changes only on purpose. The
 * columns are three facts of the compiled forms. The first tells whether a text holds an expression (decided when it
 * is compiled). The second is the value of a text compiled as one expression: only its first expression, or the whole
 * text as JEXL when it holds none. The third is a text compiled as a template, filled: every expression replaced and
 * the text around it kept, and an expression whose value is null fails (before, a null became the text null, so
 * ${nothing} gave null and x${nothing}y gave xnully). ExpressionCallSitePinsTest pins which call site uses which. Outcomes are as the code gives
 * them, defects included. A cell is the type and the value, the word null, or the exception type; a text that holds an
 * expression that is not valid does not compile, so each of its cells is the compiler's ExpressionSyntaxException.
 *
 * The variables are a and b (the texts A and B), n (the number 5) and nothing (no value); there is no configuration
 * unless a test names one.
 */
class ExpressionPinsTest {

    // the field a filled template names when an expression of it is null
    static final String FIELD = "url";

    static ExpressionScope scope(Map<String, String> configuration) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("a", "A");
        variables.put("b", "B");
        variables.put("n", 5);
        variables.put("nothing", null);
        ExecutionContext context = new ExecutionContext.Builder().variables(variables).build();
        if (configuration != null) {
            context.services().register(ConfigurationMap.class, new ConfigurationMap(configuration));
        }
        return ExpressionScope.of(context);
    }

    static String outcome(Supplier<Object> supplier) {
        try {
            Object value = supplier.get();
            return value == null ? "null" : value.getClass().getSimpleName() + ":" + value;
        } catch (RuntimeException | Error e) {
            return "throws " + e.getClass().getSimpleName();
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
            # input        | isExpression    | expression value                         | filled template
            plain          | Boolean:false   | throws Variable                          | String:plain
            1 + 2          | Boolean:false   | Integer:3                                | String:1 + 2
            a              | Boolean:false   | String:A                                 | String:a
            ${a}           | Boolean:true    | String:A                                 | String:A
            ${a}-${b}      | Boolean:true    | String:A                                 | String:A-B
            x${a}y         | Boolean:true    | String:A                                 | String:xAy
            x${a}}y        | Boolean:true    | String:A                                 | String:xA}y
            ${a}}          | Boolean:true    | String:A                                 | String:A}
            $${a}          | Boolean:true    | String:A                                 | String:$A
            ${ {"k":1}.k } | Boolean:true    | Integer:1                                | String:1
            x${ {"k":{"j":2}}.k.j }y | Boolean:true | Integer:2                       | String:x2y
            ${a == "}" ? 1 : 2} | Boolean:true | Integer:2                            | String:2
            ${b == "{" ? 1 : 2}} | Boolean:true | Integer:2                           | String:2}
            ${"x\\"}"}     | Boolean:true    | String:x"}                               | String:x"}
            ${n}           | Boolean:true    | Integer:5                                | String:5
            ${n + 1}       | Boolean:true    | Integer:6                                | String:6
            x${n}y         | Boolean:true    | Integer:5                                | String:x5y
            ${nothing}     | Boolean:true    | null                                     | throws EvaluationException
            x${nothing}y   | Boolean:true    | null                                     | throws EvaluationException
            ${missing}     | Boolean:true    | throws Variable                          | throws Variable
            x${missing}y   | Boolean:true    | throws Variable                          | throws Variable
            ${ENV.foo}     | Boolean:true    | null                                     | throws EvaluationException
            $a             | Boolean:false   | throws Variable                          | String:$a
            a}             | Boolean:false   | throws Parsing                           | String:a}
            ${}            | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            ${ }           | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            ${a            | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            x${a}y${b      | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            ${a == "}      | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            ${a +}         | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            ${a}-${b +}    | throws ExpressionSyntaxException | throws ExpressionSyntaxException | throws ExpressionSyntaxException
            """)
    void thatAnExpressionShapeGivesTodaysOutcome(String input, String isExpression, String expressionValue, String filledTemplate) {
        ExpressionScope scope = scope(null);
        assertEquals(isExpression, outcome(() -> ExpressionCompiler.template(input).isExpression()), "isExpression of a template");
        assertEquals(isExpression, outcome(() -> ExpressionCompiler.expression(input).isExpression()), "isExpression of an expression");
        assertEquals(expressionValue, outcome(() -> ExpressionCompiler.expression(input).value(scope)), "expression value");
        assertEquals(filledTemplate, outcome(() -> ExpressionCompiler.template(input).text(scope, FIELD)), "filled template");
    }

    // a brace in a string quoted with ' does not count either, and \' escapes the quote; the table above quotes with '
    @Test
    void thatABraceInASingleQuotedStringDoesNotEndTheExpression() {
        ExpressionScope scope = scope(null);
        assertEquals("Integer:1", outcome(() -> ExpressionCompiler.expression("${ {'a':1}.a }").value(scope)));
        assertEquals("Integer:2", outcome(() -> ExpressionCompiler.expression("${a == '}' ? 1 : 2}").value(scope)));
        assertEquals("String:'}", outcome(() -> ExpressionCompiler.expression("${'\\'}'}").value(scope)));
        assertEquals("String:x}}", outcome(() -> ExpressionCompiler.template("x${'}'}}").text(scope, FIELD)));
        assertEquals("throws ExpressionSyntaxException", outcome(() -> ExpressionCompiler.template("${a == '}")));
    }

    // a brace in a string quoted with backticks does not count either
    @Test
    void thatABraceInABacktickStringDoesNotEndTheExpression() {
        ExpressionScope scope = scope(null);
        assertEquals("String:}", outcome(() -> ExpressionCompiler.expression("${`}`}").value(scope)));
        assertEquals("String:x{}", outcome(() -> ExpressionCompiler.template("x${`{`}}").text(scope, FIELD)));
    }

    // a null in a template fails with a message that names the field and shows the expression, and no value of the
    // text, also not the value of an expression before it; a log line shows the null as the text null
    @Test
    void thatANullInATemplateNamesTheFieldAndTheExpression() {
        ExpressionScope scope = scope(Map.of("spec.token", "s3cr3t"));
        CompiledTemplate template = ExpressionCompiler.template("Bearer ${ENV.token} ${nothing}");

        EvaluationException failure = assertThrows(EvaluationException.class, () -> template.text(scope, "headers[Authorization]"));

        assertEquals("The expression ${nothing} in headers[Authorization] is null: a null cannot be written into a text",
                failure.getMessage());
        assertFalse(failure.getMessage().contains("s3cr3t"));
        assertEquals("Bearer s3cr3t null", template.logText(scope));
        assertEquals("plain", ExpressionCompiler.template("plain").text(scope, FIELD), "a text without an expression");
        assertEquals("null", outcome(() -> ExpressionCompiler.template(null).text(scope, FIELD)), "a template without a text");
    }

    // what a text that does not compile reports: its code, the offsets of the problem in the text, and a message that
    // shows the expression; an expression's line and column are JEXL's
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            # input      | code                     | range | message
            ${}          | expression.syntax        | 0-3   | The expression ${} is empty
            x${ }y       | expression.syntax        | 1-5   | The expression ${ } is empty
            ${a          | expression.unterminated  | 0-3   | The expression that starts at offset 0 is not closed: it has no closing brace
            x${a}y${b    | expression.unterminated  | 6-9   | The expression that starts at offset 6 is not closed: it has no closing brace
            ${a == "}    | expression.unterminated  | 0-9   | The expression that starts at offset 0 is not closed: it has no closing brace
            ${a +}       | expression.syntax        | 4-5   | The expression ${a +} does not parse: parsing error in '+', at line 1, column 3 of the expression
            x${a}-${b +} | expression.syntax        | 10-11 | The expression ${b +} does not parse: parsing error in '+', at line 1, column 3 of the expression
            """)
    void thatATextThatDoesNotCompileSaysWhereAndWhy(String input, String code, String range, String message) {
        ExpressionSyntaxException failure = assertThrows(ExpressionSyntaxException.class, () -> ExpressionCompiler.template(input));
        assertEquals(code, failure.code());
        assertEquals(range, failure.start() + "-" + failure.end());
        assertEquals(message, failure.describe(input));
        assertFalse(failure.getMessage().contains(input.substring(input.lastIndexOf("${"))), "the exception's own message holds no text");
    }

    // a line of its own is counted, and a text without ${...} is JEXL itself only where a field evaluates it so
    @Test
    void thatTheProblemIsAtJexlsLineAndColumn() {
        String text = "${1 +\n\n 2 +}";
        ExpressionSyntaxException failure = assertThrows(ExpressionSyntaxException.class, () -> ExpressionCompiler.expression(text));
        assertEquals("10-11", failure.start() + "-" + failure.end(), "the second + on the third line");
        assertTrue(failure.describe(text).endsWith("at line 3, column 4 of the expression"), failure.describe(text));

        assertEquals("Boolean:false", outcome(() -> ExpressionCompiler.expression("a}").isExpression()), "used as written");
        ExpressionSyntaxException value = assertThrows(ExpressionSyntaxException.class, () -> ExpressionCompiler.value("a}"));
        assertEquals("1-2", value.start() + "-" + value.end());
        assertEquals("The expression a} does not parse: parsing error in '}', at line 1, column 2 of the expression", value.describe("a}"));
    }

    // ENV is the configuration under "spec.", without the prefix; a key it lacks, or no configuration at all (above),
    // is null, not an error
    @Test
    void thatEnvReadsTheSpecConfigurationAndAMissingKeyIsNull() {
        ExpressionScope scope = scope(Map.of("spec.foo", "bar", "other", "x"));
        assertEquals("String:bar", outcome(() -> ExpressionCompiler.expression("${ENV.foo}").value(scope)));
        assertEquals("null", outcome(() -> ExpressionCompiler.expression("${ENV.missing}").value(scope)));
        assertEquals("null", outcome(() -> ExpressionCompiler.expression("${ENV.other}").value(scope)), "a key outside spec. is not in ENV");
    }
}
