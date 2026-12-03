package io.descoped.dc.core.el;

import io.descoped.dc.api.context.ExecutionContext;

import java.util.Map;
import java.util.Set;

/**
 * The compiled texts of one run: every text a step of the plan evaluates, every variable of the specification's
 * context, and, when the plan has a JWT grant, every text variable given to the worker, compiled once by {@link ExpressionCompiler} when the worker is
 * built ({@link io.descoped.dc.core.compile.CompiledPlan}), and shared by the threads of the run.
 * A text is kept once for each way it is compiled, as a template or as an expression, whatever step it is in. The
 * worker registers the table in the services of the run's context, and the handlers read it there
 * ({@link #of(ExecutionContext)}).
 * <p>
 * A text the table does not hold is compiled when it is asked for and is not kept: every text of a step run without a
 * worker, and a text of the specification that a step evaluates in a context without the run's services (the until
 * condition a paginate checks before it fetches the next page). A handler never compiles a value the run gave a
 * variable. A query's text is not a template and is not in the table: the queries are in
 * {@link io.descoped.dc.core.query.CompiledQueries}.
 */
public final class CompiledTexts {

    private static final CompiledTexts NONE = new CompiledTexts(Map.of(), Map.of());

    private final Map<String, CompiledTemplate> templates;
    private final Map<String, CompiledExpression> expressions;

    private CompiledTexts(Map<String, CompiledTemplate> templates, Map<String, CompiledExpression> expressions) {
        this.templates = Map.copyOf(templates);
        this.expressions = Map.copyOf(expressions);
    }

    /**
     * The table of compiled texts.
     *
     * @param templates   the texts compiled as templates, by their text
     * @param expressions the texts compiled as expressions, by their text
     * @return the table
     */
    public static CompiledTexts of(Map<String, CompiledTemplate> templates, Map<String, CompiledExpression> expressions) {
        return new CompiledTexts(templates, expressions);
    }

    /**
     * The table of the run a context belongs to, from its services; for a context without one, a table that holds no
     * text, so that every text is compiled when it is asked for.
     *
     * @param context the context
     * @return the table
     */
    public static CompiledTexts of(ExecutionContext context) {
        CompiledTexts texts = context.services().get(CompiledTexts.class);
        return texts != null ? texts : NONE;
    }

    /**
     * A text compiled as a template: the table's, or else compiled now and not kept.
     *
     * @param text the text, or {@code null}
     * @return the template
     * @throws ExpressionSyntaxException if the text is compiled now and an expression of it is not valid
     */
    public CompiledTemplate template(String text) {
        CompiledTemplate template = text == null ? null : templates.get(text);
        return template != null ? template : ExpressionCompiler.template(text);
    }

    /**
     * A text compiled as one expression: the table's, or else compiled now and not kept.
     *
     * @param text the text, or {@code null}
     * @return the expression
     * @throws ExpressionSyntaxException if the text is compiled now and an expression of it is not valid
     */
    public CompiledExpression expression(String text) {
        CompiledExpression expression = text == null ? null : expressions.get(text);
        return expression != null ? expression : ExpressionCompiler.expression(text);
    }

    /**
     * The texts the table holds as templates.
     *
     * @return the texts
     */
    public Set<String> templateTexts() {
        return templates.keySet();
    }

    /**
     * The texts the table holds as expressions.
     *
     * @return the texts
     */
    public Set<String> expressionTexts() {
        return expressions.keySet();
    }
}
