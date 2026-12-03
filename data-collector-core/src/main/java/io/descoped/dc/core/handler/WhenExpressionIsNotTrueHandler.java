package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;
import io.descoped.dc.core.handler.state.ConditionType;

import java.util.Objects;

/**
 * Executes a {@code WhenExpressionIsTrue} condition: the until-condition result is the value of the node's
 * expression. It throws {@code IllegalStateException} when the identifier is not an expression.
 */
public class WhenExpressionIsNotTrueHandler extends AbstractHandler<WhenExpressionIsTrue> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public WhenExpressionIsNotTrueHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        ExecutionContext output = ExecutionContext.empty();

        // a condition without a text cannot be evaluated
        final String expression = Objects.requireNonNull(text(node.expression()), "The condition has no expression");

        // a text without an expression is refused with an IllegalStateException
        boolean isTrue = CompiledTexts.of(input).expression(expression).isTrue(ExpressionScope.of(input));

        output.state(ConditionType.UNTIL_CONDITION_RESULT, isTrue);
        return output;
    }
}
