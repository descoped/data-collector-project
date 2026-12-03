package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.handler.state.ConditionType;

/**
 * Executes a {@code WhenVariableIsNull} condition: the until-condition result is true when the node's variable is
 * missing from the context or {@code null}.
 */
public class WhenVariableIsNullHandler extends AbstractHandler<WhenVariableIsNull> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public WhenVariableIsNullHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        ExecutionContext output = ExecutionContext.empty();

        final String variableName = node.identifier();
        final boolean variableExists = input.variables().containsKey(variableName);
        final Object variableValue = input.variables().get(variableName);

        boolean isNull = !variableExists || variableValue == null;
        output.state(ConditionType.UNTIL_CONDITION_RESULT, isNull);
        return output;
    }
}
