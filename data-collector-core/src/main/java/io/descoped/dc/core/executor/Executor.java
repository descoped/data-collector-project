package io.descoped.dc.core.executor;

import io.descoped.dc.api.Execution;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.handler.Handlers;
import io.descoped.dc.core.observer.EngineObservers;

/**
 * Runs a step of a plan with the handler made for it.
 */
public class Executor {

    private Executor() {
    }

    /**
     * Creates the handler for the step and executes it with the input, observed by the engine observers as the step's
     * node.
     *
     * @param step  the plan step
     * @param input the input context
     * @return the output context
     */
    public static ExecutionContext execute(PlanStep step, ExecutionContext input) {
        Execution executionHandler = Handlers.createHandlerFor(step);
        Observation observation = EngineObservers.instance().nodeStarted(EngineObservers.nodeEvent(input, step.node()));
        try {
            return executionHandler.execute(input);
        } catch (RuntimeException e) {
            observation.failed(e);
            throw e;
        } finally {
            observation.close();
        }
    }

}
