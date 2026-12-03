package io.descoped.dc.core.el;

import java.util.List;
import java.util.Objects;

/**
 * A text compiled as a template: its literal pieces and the expressions between them, each parsed once. A template is
 * immutable and is evaluated by many threads at once. Made by {@link ExpressionCompiler#template(String)}.
 */
public final class CompiledTemplate {

    private final String text;
    private final boolean expression;
    // the text before each expression, and after the last one: one more than the expressions
    private final List<String> literals;
    private final List<ParsedExpression> expressions;

    CompiledTemplate(String text, boolean expression, List<String> literals, List<ParsedExpression> expressions) {
        this.text = text;
        this.expression = expression;
        this.literals = List.copyOf(literals);
        this.expressions = List.copyOf(expressions);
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
     * The text with each expression replaced by its value, and the text around it kept; a {@code null} value is the
     * text {@code null}. A text that holds no expression ({@link #isExpression()}) is given as it is, also
     * {@code null}.
     *
     * @param scope the scope
     * @return the text
     * @throws RuntimeException the exception of the first expression that fails, in the order of the text
     */
    public String text(ExpressionScope scope) {
        return expression ? filledText(scope) : text;
    }

    /**
     * The text with every match of the template scanner replaced by its value, and the text around it kept, also when
     * the text holds no expression by {@link #isExpression()}: a match such as {@code ${}} is then evaluated, and
     * fails.
     *
     * @param scope the scope
     * @return the text
     * @throws NullPointerException if the template has no text (a request without a URL)
     * @throws RuntimeException     the exception of the first expression that fails, in the order of the text
     */
    public String filledText(ExpressionScope scope) {
        Objects.requireNonNull(text, "The template has no text");
        StringBuilder filled = new StringBuilder();
        for (int i = 0; i < expressions.size(); i++) {
            filled.append(literals.get(i));
            filled.append(expressions.get(i).evaluate(scope));
        }
        filled.append(literals.getLast());
        return filled.toString();
    }

    // the parsed expressions, in the order of the text
    List<ParsedExpression> expressions() {
        return expressions;
    }
}
