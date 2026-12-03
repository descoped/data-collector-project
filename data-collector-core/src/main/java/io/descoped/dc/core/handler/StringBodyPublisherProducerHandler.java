package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;

import java.util.Objects;

/**
 * Executes a {@code StringBodyPublisherProducer} node: evaluates the expressions in the node's text and returns it as
 * bytes, the {@code BodyPublisherProducer} state.
 */
public class StringBodyPublisherProducerHandler extends AbstractHandler<StringBodyPublisherProducer> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public StringBodyPublisherProducerHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        String template = Objects.requireNonNull(text(node.text()), "A string body has no text");
        String text = CompiledTexts.of(context).template(template).text(ExpressionScope.of(context), "text");
        return ExecutionContext.empty().state(BodyPublisherProducer.class, text.getBytes());
    }

}
