package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.executor.Executor;

/**
 * Executes an {@code Execute} node: evaluates the node's input variable queries on the current page entry (or the
 * response body), checks that every required input variable is set, and executes the function it calls with them: the child step
 * the plan expanded the call into.
 */
public class ExecuteHandler extends AbstractNodeHandler<Execute> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public ExecuteHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        ExecutionContext executeTargetInput = ExecutionContext.of(super.execute(input));

        // process inputVariable
        for (String inputVariableName : node.inputVariables().keySet()) {

            // PageEntry is propagated by ParallelHandler; used to resolve Entry document. Or else, fallback to response content
            Object content = null;
            PageEntryState itemListItem = input.state(PageEntryState.class);
            Response response = input.state(Response.class);
            if (itemListItem != null) {
                content = itemListItem.nodeObject;

            } else if (response != null) {
                content = input.state(Response.class).body();
            }

            if (content != null) {
                // TODO inputVariable state aggregation needs to be verified wrt side effects
                String inputVariableValue = Queries.from(executeTargetInput, step.child("inputVariables", inputVariableName)).evaluateStringLiteral(content);
                executeTargetInput.variables().put(inputVariableName, inputVariableValue);
            }
        }

        // validate required input variables
        for (String requiredInput : node.requiredInputs()) {
            if (!executeTargetInput.variables().containsKey(requiredInput)) {
                throw new ExecutionException(String.format("Required input variable: '%s' NOT found!", requiredInput));
            }
        }

        // execute the function: the plan has it as the child step of this one
        return Executor.execute(step.target(), executeTargetInput);
    }
}
