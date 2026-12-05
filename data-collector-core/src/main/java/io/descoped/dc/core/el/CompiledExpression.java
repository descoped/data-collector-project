package io.descoped.dc.core.el;

import java.util.Set;

/**
 * A text compiled as one expression: the first {@code ${...}} of the text, parsed once, and the text around it
 * dropped; a text that holds none is parsed as an expression itself, so a bare name is a variable. A compiled
 * expression is immutable and is evaluated by many threads at once. Made by
 * {@link ExpressionCompiler#expression(String)} and {@link ExpressionCompiler#value(String)}.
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
     * Whether the text holds an expression, a {@code ${...}}. Decided when the text was compiled.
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
     * @throws RuntimeException the exception of the expression: a variable that is not set, a text without an
     *                          expression that is not JEXL, and so on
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
     * The variables the expression reads when it is evaluated: those of the expression that is evaluated, the first of
     * the text, whose evaluation fails when the variable is not set. A name JEXL reads without failing when it is not
     * set ({@code x ?? 'a'}) is not among them; a text that is not parsed reads none.
     *
     * @return the names
     */
    public Set<String> variables() {
        return parsed.variables();
    }

    // the parsed expression
    ParsedExpression parsed() {
        return parsed;
    }
}
