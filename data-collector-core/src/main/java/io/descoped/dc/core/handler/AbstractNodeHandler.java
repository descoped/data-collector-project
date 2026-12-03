package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.plan.PlanStep;

/**
 * The base of the handlers of {@code Node}s: its {@link #execute(ExecutionContext)} lays the context of the run's
 * specification ({@link io.descoped.dc.core.executor.SpecificationRun}) under the input context, and subclasses call
 * it first.
 *
 * @param <T> the type of node the handler executes
 */
public abstract class AbstractNodeHandler<T extends Node> extends AbstractHandler<T> {

    /**
     * Creates a handler for a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    protected AbstractNodeHandler(PlanStep step) {
        super(step);
    }

    /**
     * Returns an enriched context with global configuration applied (if present)
     *
     * @param context input context
     * @return input context
     */
    @Override
    public ExecutionContext execute(ExecutionContext context) {
        return configureContext(context);
    }
}
