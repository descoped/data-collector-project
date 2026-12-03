package io.descoped.dc.core.el;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.Operation;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.Value;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.plan.PlanStep;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The compiled texts of one run: every text a step of the plan evaluates, and every variable of the specification's
 * context, compiled once by {@link ExpressionCompiler} when the worker is built, and shared by the threads of the run.
 * A text is kept once for each way it is compiled, as a template or as an expression, whatever step it is in. The
 * worker registers the table in the services of the run's context, and the handlers read it there
 * ({@link #of(ExecutionContext)}).
 * <p>
 * A text the table does not hold is compiled when it is asked for and is not kept: a text that only exists while the
 * run goes, such as the value of a variable, and every text of a step run without a worker.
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
     * Compiles the texts of a plan: the texts its steps evaluate, and the variables of its specification's context as
     * a paginate evaluates them. A text whose expression does not parse is kept with its failure, which its
     * evaluation throws.
     *
     * @param plan the plan
     * @return the table
     */
    public static CompiledTexts of(Plan plan) {
        Collector collector = new Collector();
        collector.step(plan.root());
        plan.specification().flowContext().variables().values()
                .forEach(value -> collector.expression(String.valueOf(value)));
        return new CompiledTexts(collector.templates, collector.expressions);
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

    // collects the texts of the steps, each field compiled the way its handler evaluates it
    private static final class Collector {

        private final Map<String, CompiledTemplate> templates = new LinkedHashMap<>();
        private final Map<String, CompiledExpression> expressions = new LinkedHashMap<>();

        void step(PlanStep step) {
            node(step.node());
            for (PlanStep child : step.children()) {
                step(child);
            }
        }

        private void node(Base node) {
            switch (node) {
                case Operation operation -> operation(operation);
                case StringBodyPublisherProducer(Template text) -> template(text);
                case JwtTokenBodyPublisherProducer producer -> jwt(producer);
                case AddContent addContent -> addContent(addContent);
                case Publish(Expression position) -> expression(position);
                case JqPath(String expression) -> template(expression);
                case XPath(String expression) -> template(expression);
                case Eval(_, _, Expression expression) -> expression(expression);
                case Paginate paginate -> paginate(paginate);
                case WhenExpressionIsTrue(Expression expression) -> expression(expression);
                default -> {
                    // no text of its own is evaluated: its parts are steps of their own
                }
            }
        }

        // the URL, and the values of the request headers
        private void operation(Operation operation) {
            template(operation.url());
            if (operation.headers() != null) {
                for (List<String> values : operation.headers().values()) {
                    values.forEach(this::template);
                }
            }
        }

        // the token, and the identity's issuer and time to live
        private void jwt(JwtTokenBodyPublisherProducer producer) {
            template(producer.token());
            if (producer.identity() instanceof JwtIdentity(_, _, JwtClaims claims) && claims != null) {
                template(claims.issuer());
                template(claims.timeToLiveInSeconds());
            }
        }

        // the position, the content key, and the state's keys and text values
        private void addContent(AddContent addContent) {
            expression(addContent.positionVariableExpression());
            template(addContent.contentKey());
            addContent.state().forEach((key, value) -> {
                expression(key);
                if (value instanceof String text) {
                    template(text);
                }
            });
        }

        // the variables, each an alias of a page variable, and the until condition's text for the log of the last page
        private void paginate(Paginate paginate) {
            paginate.variables().values().forEach(this::expression);
            template(conditionText(paginate.condition()));
        }

        private static String conditionText(Condition condition) {
            return switch (condition) {
                case WhenVariableIsNull(String identifier) -> identifier;
                case WhenExpressionIsTrue(Expression expression) -> expression == null ? null : expression.text();
                case null -> null;
            };
        }

        private void template(Value value) {
            if (value != null) {
                template(value.text());
            }
        }

        private void template(String text) {
            if (text != null) {
                templates.computeIfAbsent(text, ExpressionCompiler::template);
            }
        }

        private void expression(Value value) {
            if (value != null) {
                expression(value.text());
            }
        }

        void expression(String text) {
            if (text != null) {
                expressions.computeIfAbsent(text, ExpressionCompiler::expression);
            }
        }
    }
}
