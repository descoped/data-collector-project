package io.descoped.dc.core.el;

import java.util.Map;

/**
 * A text compiled as one expression: the first {@code ${...}} of the text, parsed once, and the text around it
 * dropped; a text that holds none is parsed as an expression itself, so a bare name is a variable. A compiled
 * expression is immutable and is evaluated by many threads at once. Made by
 * {@link ExpressionCompiler#expression(String)}.
 */
public final class CompiledExpression {

    private final String text;
    private final boolean expression;
    private final ParsedExpression parsed;

    CompiledExpression(String text, boolean expression, ParsedExpression parsed) {
        this.text = text;
        this.expression = expression;
        this.parsed = parsed;
    }

    /**
     * Whether the text holds an expression: {@code ${...}} with at least one character between the braces, none of
     * them a closing brace. Decided when the text was compiled.
     *
     * @return {@code true} if it holds one
     */
    public boolean isExpression() {
        return expression;
    }

    /**
     * The value, with its type: of the first expression of the text, or of the whole text when it holds none.
     *
     * @param scope the scope
     * @return the value, {@code null} for a {@code null} value
     * @throws RuntimeException the exception of the expression: a variable that is not set, an expression that does
     *                          not parse, and so on
     */
    public Object value(ExpressionScope scope) {
        return parsed.evaluate(scope);
    }

    /**
     * The value as a string, as a position is: the value must be a {@code String}.
     *
     * @param scope the scope
     * @return the value, {@code null} for a {@code null} value
     * @throws ClassCastException if the value is not a {@code String}
     */
    public String string(ExpressionScope scope) {
        return (String) value(scope);
    }

    /**
     * The value turned to text: a number gives its text, and {@code null} stays {@code null}.
     *
     * @param scope the scope
     * @return the text of the value, or {@code null}
     */
    public String text(ExpressionScope scope) {
        Object value = value(scope);
        return value != null ? value.toString() : null;
    }

    /**
     * The value as a condition: the text must hold an expression, and its value must be a {@code Boolean}.
     *
     * @param scope the scope
     * @return the value
     * @throws IllegalStateException if the text holds no expression
     * @throws NullPointerException  if the value is {@code null}
     * @throws ClassCastException    if the value is not a {@code Boolean}
     */
    public boolean isTrue(ExpressionScope scope) {
        if (!expression) {
            throw new IllegalStateException("Not a valid expression: " + text);
        }
        return (boolean) value(scope);
    }

    /**
     * The value when the text holds an expression, or else a value given by the caller.
     *
     * @param scope     the scope
     * @param otherwise the value when the text holds no expression
     * @return the value
     */
    public Object valueOr(ExpressionScope scope, Object otherwise) {
        return expression ? value(scope) : otherwise;
    }

    /**
     * Whether the text holds an expression whose text is the name of one of the variables, so that its value is that
     * variable's.
     *
     * @param variables the variables
     * @return {@code true} if the first expression of the text names one of them
     */
    public boolean isVariableOf(Map<String, ?> variables) {
        return expression && variables.containsKey(parsed.expression());
    }

    // the parsed expression
    ParsedExpression parsed() {
        return parsed;
    }
}
