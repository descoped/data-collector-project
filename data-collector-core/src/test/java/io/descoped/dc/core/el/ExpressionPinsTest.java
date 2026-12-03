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

/*
 * Pin: what the expression language does with every shape a call site passes it, so it changes only on purpose. The
 * columns are three facts of the compiled forms. The first tells whether a text holds an expression (decided when it
 * is compiled). The second is the value of a text compiled as one expression: only its first expression, or the whole
 * text as JEXL when it holds none. The third is a text compiled as a template, filled: every expression replaced and
 * the text around it kept. ExpressionCallSitePinsTest pins which call site uses which. Outcomes are as the code gives
 * them, defects included. A cell is the type and the value, the word null, or the exception type.
 *
 * The variables are a and b (the texts A and B), n (the number 5) and nothing (no value); there is no configuration
 * unless a test names one.
 */
class ExpressionPinsTest {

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
            x${a}}y        | Boolean:true    | String:A                                 | String:xAy
            ${a}}          | Boolean:true    | String:A                                 | String:A
            ${n}           | Boolean:true    | Integer:5                                | String:5
            ${n + 1}       | Boolean:true    | Integer:6                                | String:6
            x${n}y         | Boolean:true    | Integer:5                                | String:x5y
            ${nothing}     | Boolean:true    | null                                     | String:null
            x${nothing}y   | Boolean:true    | null                                     | String:xnully
            ${missing}     | Boolean:true    | throws Variable                          | throws Variable
            x${missing}y   | Boolean:true    | throws Variable                          | throws Variable
            ${ENV.foo}     | Boolean:true    | null                                     | String:null
            $a             | Boolean:false   | throws Variable                          | String:$a
            ${}            | Boolean:false   | throws Parsing                           | throws Parsing
            ${a            | Boolean:false   | throws Parsing                           | String:${a
            a}             | Boolean:false   | throws Parsing                           | String:a}
            """)
    void thatAnExpressionShapeGivesTodaysOutcome(String input, String isExpression, String expressionValue, String filledTemplate) {
        ExpressionScope scope = scope(null);
        assertEquals(isExpression, outcome(() -> ExpressionCompiler.template(input).isExpression()), "isExpression of a template");
        assertEquals(isExpression, outcome(() -> ExpressionCompiler.expression(input).isExpression()), "isExpression of an expression");
        assertEquals(expressionValue, outcome(() -> ExpressionCompiler.expression(input).value(scope)), "expression value");
        assertEquals(filledTemplate, outcome(() -> ExpressionCompiler.template(input).filledText(scope)), "filled template");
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
