package io.descoped.dc.core.el;

import java.util.List;

/**
 * A text compiled as a template: its literal pieces and the expressions between them, each parsed once. A template is
 * immutable and is evaluated by many threads at once. Made by {@link ExpressionCompiler#template(String)}.
 */
public final class CompiledTemplate {

    private final String text;
    // the text before each expression, and after the last one: one more than the expressions
    private final List<String> literals;
    private final List<ParsedExpression> expressions;

    CompiledTemplate(String text, List<String> literals, List<ParsedExpression> expressions) {
        this.text = text;
        this.literals = List.copyOf(literals);
        this.expressions = List.copyOf(expressions);
    }

    /**
     * Whether the text holds an expression, a {@code ${...}}. Decided when the text was compiled.
     *
     * @return {@code true} if it holds one
     */
    public boolean isExpression() {
        return !expressions.isEmpty();
    }

    /**
     * The text with each expression replaced by its value, and the text around it kept: a text dc uses, such as a
     * request's URL, a header's value, a body or a content key. A text that holds no expression
     * ({@link #isExpression()}) is given as it is, also {@code null}. An expression whose value is {@code null}
     * fails: a {@code null} is never written into the text.
     *
     * @param scope the scope
     * @param field what the text is, named in the failure of a {@code null}: the field of the step, such as
     *              {@code url} or {@code headers[Accept]}
     * @return the text; {@code null} for a template without a text
     * @throws EvaluationException if the value of an expression is {@code null}; the message names the field and
     *                             shows the expression, which is the specification's text, never a value
     * @throws RuntimeException    the exception of the first expression that fails, in the order of the text
     */
    public String text(ExpressionScope scope, String field) {
        if (!isExpression()) {
            return text;
        }
        StringBuilder filled = new StringBuilder();
        for (int i = 0; i < expressions.size(); i++) {
            ParsedExpression expression = expressions.get(i);
            Object value = expression.evaluate(scope);
            if (value == null) {
                throw new EvaluationException("The expression ${" + expression.expression() + "} in " + field
                        + " is null: a null cannot be written into a text");
            }
            filled.append(literals.get(i)).append(value);
        }
        return filled.append(literals.getLast()).toString();
    }

    /**
     * The text for a log line: filled as {@link #text(ExpressionScope, String)} fills it, except that a {@code null}
     * value is the text {@code null}, so that the log line never fails. Nothing but a log line reads it.
     *
     * @param scope the scope
     * @return the text; {@code null} for a template without a text
     * @throws RuntimeException the exception of the first expression that fails, in the order of the text
     */
    public String logText(ExpressionScope scope) {
        if (!isExpression()) {
            return text;
        }
        StringBuilder filled = new StringBuilder();
        for (int i = 0; i < expressions.size(); i++) {
            filled.append(literals.get(i)).append(expressions.get(i).evaluate(scope));
        }
        return filled.append(literals.getLast()).toString();
    }

    // the parsed expressions, in the order of the text
    List<ParsedExpression> expressions() {
        return expressions;
    }
}
