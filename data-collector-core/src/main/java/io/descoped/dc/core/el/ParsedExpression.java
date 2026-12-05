package io.descoped.dc.core.el;

import org.apache.commons.jexl3.JexlEngine;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlExpression;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

/**
 * One JEXL expression, parsed once by the sandbox's engine. A parsed expression is immutable and is evaluated by many
 * threads at once. One that is not parsed is parsed when it is evaluated, so its evaluation throws: a text that holds
 * no {@code ${...}} and is not JEXL, which many fields use as it is written, and every expression while a registered
 * {@link io.descoped.dc.api.el.ExpressionFunctions} has a name that is not valid or is taken.
 */
final class ParsedExpression {

    private static final Logger LOG = LoggerFactory.getLogger(ParsedExpression.class);

    private final String source;
    private final String expression;
    private final JexlExpression parsed;
    private final Set<String> variables;
    private final Set<String> environment;

    private ParsedExpression(String source, String expression, JexlExpression parsed) {
        this.source = source;
        this.expression = expression;
        this.parsed = parsed;
        this.variables = VariableReads.of(parsed);
        this.environment = VariableReads.keys(parsed, ExpressionScope.ENV);
    }

    /**
     * Parses an expression.
     *
     * @param source     the text of the specification the expression is taken from, for the log of a failed evaluation
     * @param expression the JEXL text
     * @return the parsed expression; one that is not parsed when the engine cannot be had, whose problem each
     * evaluation throws
     * @throws JexlException if the expression does not parse
     */
    static ParsedExpression parse(String source, String expression) {
        JexlEngine engine;
        try {
            engine = Sandbox.engine();
        } catch (IllegalStateException e) {
            // the providers' problem is thrown by each evaluation, which asks for the engine again
            return new ParsedExpression(source, expression, null);
        }
        return new ParsedExpression(source, expression, engine.createExpression(expression));
    }

    /**
     * Parses a text that may not be JEXL, such as a variable's text that is used as it is written: a text that does
     * not parse is not parsed, and its evaluation throws JEXL's exception.
     *
     * @param source     the text of the specification
     * @param expression the text, or {@code null}
     * @return the parsed expression, or one that is not parsed
     */
    static ParsedExpression unparsedWhenNotJexl(String source, String expression) {
        try {
            return parse(source, expression);
        } catch (RuntimeException e) {
            // not JEXL: parsed again, and so thrown, only if it is evaluated
            return new ParsedExpression(source, expression, null);
        }
    }

    /**
     * Evaluates the expression in a scope. The log line of a failure shows the text and the names of the variables,
     * never a variable's value. The text is one of the specification, never a variable given to the worker or a value
     * the run gave.
     *
     * @param scope the scope
     * @return the value
     * @throws EvaluationException   if the expression fails with a checked exception
     * @throws IllegalStateException if a registered {@link io.descoped.dc.api.el.ExpressionFunctions} has a name that
     *                               is not valid or is taken
     */
    Object evaluate(ExpressionScope scope) {
        try {
            JexlExpression jexlExpression = parsed != null ? parsed : Sandbox.engine().createExpression(expression);
            return jexlExpression.evaluate(scope.jexlContext());
        } catch (RuntimeException e) {
            logFailure(scope);
            throw e;
        } catch (Exception e) {
            logFailure(scope);
            throw new EvaluationException(e);
        }
    }

    // says which text failed and which variables it could read; the exception itself is logged by whoever handles it
    private void logFailure(ExpressionScope scope) {
        LOG.error("Error evaluating expr: '{}', exprKey: '{}' with variables: {}", source, expression, scope.names());
    }

    // the JEXL text
    String expression() {
        return expression;
    }

    // the parsed expression, or null when it is not parsed
    JexlExpression parsed() {
        return parsed;
    }

    // the variables the expression reads (VariableReads); none when it is not parsed
    Set<String> variables() {
        return variables;
    }

    // the keys of ENV the expression reads (VariableReads.keys), null for a read of any key; none when it is not parsed
    Set<String> environment() {
        return environment;
    }
}
