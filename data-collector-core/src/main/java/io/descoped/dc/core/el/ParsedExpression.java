package io.descoped.dc.core.el;

import org.apache.commons.jexl3.JexlExpression;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One JEXL expression, parsed once by the sandbox's engine, or the failure of parsing it. A parsed expression is
 * immutable and is evaluated by many threads at once. One that failed is parsed again when it is evaluated, so the
 * evaluation throws the exception it threw before expressions were compiled, a new one each time.
 */
final class ParsedExpression {

    private static final Logger LOG = LoggerFactory.getLogger(ParsedExpression.class);

    private final String source;
    private final String expression;
    private final JexlExpression parsed;
    private final RuntimeException failure;

    private ParsedExpression(String source, String expression, JexlExpression parsed, RuntimeException failure) {
        this.source = source;
        this.expression = expression;
        this.parsed = parsed;
        this.failure = failure;
    }

    /**
     * Parses an expression; a failure is kept, not thrown.
     *
     * @param source     the text of the specification the expression is taken from, for the log of a failed evaluation
     * @param expression the JEXL text
     * @return the parsed expression
     */
    static ParsedExpression parse(String source, String expression) {
        try {
            return new ParsedExpression(source, expression, Sandbox.engine().createExpression(expression), null);
        } catch (RuntimeException e) {
            return new ParsedExpression(source, expression, null, e);
        }
    }

    /**
     * Evaluates the expression in a scope. The log line of a failure shows the text and the names of the variables,
     * never a variable's value. The text is the specification's, except where a handler evaluates a text made at run
     * time: the JWT producer evaluates the current value of each variable, so there the text is that value.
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

    // the parsed expression, or null when parsing failed
    JexlExpression parsed() {
        return parsed;
    }

    // the exception parsing threw, or null when it was parsed
    RuntimeException failure() {
        return failure;
    }
}
