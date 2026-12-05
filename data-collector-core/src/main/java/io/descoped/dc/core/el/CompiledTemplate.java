package io.descoped.dc.core.el;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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
     * The text with each expression replaced by the text of its value ({@link ValueText}), and the text around it
     * kept: a text dc uses, such as a request's URL, a header's value, a body or a content key. A text that holds no expression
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
            filled.append(literals.get(i)).append(ValueText.of(value));
        }
        return filled.append(literals.getLast()).toString();
    }

    /**
     * The variables the template reads when it is filled: those of each of its expressions whose evaluation fails
     * when the variable is not set. A name JEXL reads without failing when it is not set ({@code x ?? 'a'}) is not
     * among them.
     *
     * @return the names, in the order of the text
     */
    public Set<String> variables() {
        Set<String> names = new LinkedHashSet<>();
        expressions.forEach(expression -> names.addAll(expression.variables()));
        return names;
    }

    /**
     * The keys of {@code ENV} the template reads by name ({@code ENV.folder}, {@code ENV.'folder'},
     * {@code ENV['folder']}).
     *
     * @return the keys, in the order of the text
     */
    public Set<String> environmentKeys() {
        Set<String> keys = new LinkedHashSet<>();
        expressions.forEach(expression -> expression.environment().stream().filter(Objects::nonNull)
                .forEach(keys::add));
        return keys;
    }

    /**
     * Whether the template reads {@code ENV} by a key it does not name: {@code ENV[name]}, a method of {@code ENV},
     * or {@code ENV} itself, any of whose keys it may read.
     *
     * @return {@code true} if it does
     */
    public boolean readsAnyEnvironmentKey() {
        return expressions.stream().anyMatch(expression -> expression.environment().contains(null));
    }

    // the parsed expressions, in the order of the text
    List<ParsedExpression> expressions() {
        return expressions;
    }
}
