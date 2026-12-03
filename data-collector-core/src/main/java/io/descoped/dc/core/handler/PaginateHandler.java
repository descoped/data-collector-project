package io.descoped.dc.core.handler;

import io.descoped.dc.api.PageContext;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTemplate;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;
import io.descoped.dc.core.executor.Executor;
import io.descoped.dc.core.executor.SpecificationRun;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Executes a {@code Paginate} node: evaluates the flow's global variables into the context, then fetches pages one
 * after another, prefetching the next page when the number of pending positions falls below the node's threshold, until
 * the end of the stream or the node's until condition.
 */
public class PaginateHandler extends AbstractNodeHandler<Paginate> {

    static final String ADD_PAGE_CONTENT = "ADD_PAGE_CONTENT";
    static final String ADD_PAGE_CONTENT_TO_POSITION = "ADD_PAGE_CONTENT_TO_POSITION";
    private static final Logger LOG = LoggerFactory.getLogger(PaginateHandler.class);


    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public PaginateHandler(PlanStep step) {
        super(step);
    }

    /**
     * The Worker manages the pagination lifecycle
     */
    @Override
    public ExecutionContext execute(ExecutionContext context) {
        evaluateGlobalContext(context);

        try {
            if (context.services().contains(HealthWorkerMonitor.class)) {
                context.services().get(HealthWorkerMonitor.class).request().setPrefetchThreshold(node.threshold());
            }
            PaginationLifecycle lifecycle = new PaginationLifecycle(node.threshold(), this);
            return lifecycle.start(context);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    private void evaluateGlobalContext(ExecutionContext context) {
        SpecificationRun run = context.services().get(SpecificationRun.class);
        if (run == null) {
            // a paginate run without a worker has no specification whose variables it could evaluate
            return;
        }
        // a new context of the specification's variables, headers and global state, with the run's services and topic
        ExecutionContext globalContext = run.specificationContext(context);

        // evaluate expression given that there is an identifier that matches
        CompiledTexts texts = CompiledTexts.of(context);
        Map<String, Object> globalVariables = new LinkedHashMap<>(globalContext.variables());
        for (String variableName : globalContext.variables().keySet()) {
            Object variableValue = globalContext.variable(variableName);

            // evaluate global variable expression: the typed value of its first expression; a value without one is
            // kept as it is
            CompiledExpression expression = texts.expression(String.valueOf(variableValue));
            if (expression.isExpression()) {
                LOG.info("Evaluate global configuration variable: {} => {}", variableName, variableValue);
            }
            // a scope is built only for a variable that holds an expression
            globalVariables.put(variableName, expression.isExpression()
                    ? expression.value(ExpressionScope.of(globalContext)) : variableValue);
        }

        // prepare a fresh evaluated global-context
        ExecutionContext evaluatedGlobalContext = new ExecutionContext.Builder()
                .of(run.specificationContext(context))
                .variables(globalVariables)
                .build();

        // merge global with paginate-context
        context.merge(evaluatedGlobalContext);
    }

    /**
     * Execute targets
     * <p>
     * Fetches one page: executes each target of the node with the node's variables and merges their outputs. When the
     * node's until condition holds on the output, the output's page context is marked as the end of the stream.
     *
     * @param input the context of the page
     * @return the merged output of the targets, with the page context
     */
    public ExecutionContext doPage(ExecutionContext input) {
        ExecutionContext output = ExecutionContext.of(input);

        for (PlanStep target : step.children("targets")) {
            ExecutionContext targetInput = ExecutionContext.of(input);

            // merge input variables with node variables
            node.variables().forEach((name, variableValue) -> {
                if (targetInput.variable(name) == null) {
                    targetInput.variable(name, variableValue);
                }
            });

            // evaluate expression given that there is an identifier that matches
            CompiledTexts texts = CompiledTexts.of(input);
            for (Map.Entry<String, String> variable : node.variables().entrySet()) {
                String variableName = variable.getKey();
                CompiledExpression alias = texts.expression(variable.getValue());
                if (alias.isVariableOf(input.variables())) {
                    targetInput.variables().put(variableName, alias.value(ExpressionScope.of(input)));
                }
            }

            targetInput.state(ADD_PAGE_CONTENT, node.addPageContent());
            targetInput.state(ADD_PAGE_CONTENT_TO_POSITION, node.positionVariable());

            // add correlation-id on fan-out

            ExecutionContext targetOutput = Executor.execute(target, targetInput);

            // merge returned variables
            output.merge(targetOutput);

            // TODO fix keep the previous page correlation-id reference
        }

        // set end-of-stream if until-condition is met
        if (Conditions.untilCondition(step.child("condition"), output)) {
            PageContext pageContext = output.state(PageContext.class);
            if (pageContext == null) {
                pageContext = new PageContext.Builder()
                        .addNextPosition(node.positionVariable(), null)
                        .build();
            }
            pageContext.setEndOfStream(true);
            output.state(PageContext.class, pageContext);

            LOG.trace("Until condition satisfied, setting end-of-stream. {} with returnVariables={}", evalCondition(output), pageContext.nextPositionMap());
        }

        return output;
    }

    private Object evalCondition(ExecutionContext output) {
        String expr = conditionText(node.condition());
        CompiledTemplate condition = CompiledTexts.of(output).template(expr);
        if (condition.isExpression()) {
            String result = condition.text(ExpressionScope.of(output));
            return String.format("Expression: [\"%s\" = %s]", expr, result);
        } else {
            return String.format("Expression: [\"%s\" = %s]", expr, output.variable(expr));
        }
    }

    // the text of a condition: the name of its variable, or its expression
    private static String conditionText(Condition condition) {
        return switch (condition) {
            case WhenVariableIsNull(String identifier) -> identifier;
            case WhenExpressionIsTrue(Expression expression) -> text(expression);
        };
    }

}
