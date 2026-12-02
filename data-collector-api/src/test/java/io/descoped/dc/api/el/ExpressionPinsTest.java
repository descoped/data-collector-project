package io.descoped.dc.api.el;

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
 * Pin (plan row 0.5a): what the expression language does today with every shape a call site passes it, so stage 1
 * and 2 change it only on purpose. The call sites use three methods. The first tells whether a string holds an
 * expression. The second evaluates only the first expression in a string, or the whole string as JEXL when it holds
 * none. The third replaces every expression and keeps the text around it. ExpressionCallSitePinsTest in core pins
 * which call site uses which. Outcomes are as the code gives them, defects included. A cell is the type and the value,
 * the word null, or the exception type.
 *
 * The variables are a and b (the texts A and B), n (the number 5) and nothing (no value); there is no configuration
 * unless a test names one.
 */
class ExpressionPinsTest {

    static ExpressionLanguage el(Map<String, String> configuration) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("a", "A");
        variables.put("b", "B");
        variables.put("n", 5);
        variables.put("nothing", null);
        ExecutionContext context = new ExecutionContext.Builder().variables(variables).build();
        if (configuration != null) {
            context.services().register(ConfigurationMap.class, new ConfigurationMap(configuration));
        }
        return new ExpressionLanguage(context);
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
            # input        | isExpression    | evaluateExpression                       | evaluateExpressions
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
    void thatAnExpressionShapeGivesTodaysOutcome(String input, String isExpression, String evaluateExpression, String evaluateExpressions) {
        ExpressionLanguage el = el(null);
        assertEquals(isExpression, outcome(() -> el.isExpression(input)), "isExpression");
        assertEquals(evaluateExpression, outcome(() -> el.evaluateExpression(input)), "evaluateExpression");
        assertEquals(evaluateExpressions, outcome(() -> el.evaluateExpressions(input)), "evaluateExpressions");
    }

    // ENV is the configuration under "spec.", without the prefix; a key it lacks, or no configuration at all (above),
    // is null, not an error
    @Test
    void thatEnvReadsTheSpecConfigurationAndAMissingKeyIsNull() {
        ExpressionLanguage el = el(Map.of("spec.foo", "bar", "other", "x"));
        assertEquals("String:bar", outcome(() -> el.evaluateExpression("${ENV.foo}")));
        assertEquals("null", outcome(() -> el.evaluateExpression("${ENV.missing}")));
        assertEquals("null", outcome(() -> el.evaluateExpression("${ENV.other}")), "a key outside spec. is not in ENV");
    }
}
