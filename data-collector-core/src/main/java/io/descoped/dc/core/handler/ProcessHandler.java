package io.descoped.dc.core.handler;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.services.ObjectCreator;
import io.descoped.dc.core.executor.ProcessorRegistry;

/**
 * Executes a {@code Process} node: finds the processor the node names in the run's {@link ProcessorRegistry}, creates
 * it with the context's services, runs it with the response, and returns its output. It throws
 * {@code IllegalStateException} when the output lacks any of the node's required output variables.
 */
public class ProcessHandler extends AbstractNodeHandler<Process> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public ProcessHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        super.execute(input);
        ProcessorRegistry processors = input.services().get(ProcessorRegistry.class);
        if (processors == null) {
            throw new IllegalStateException("The context has no ProcessorRegistry: a Process runs in a worker's run");
        }
        Processor processInstance = ObjectCreator.newInstance(processors.processorClass(node.processor()), input.services());

        ExecutionContext processInput = ExecutionContext.of(input);
        processInput.state(Response.class, input.state(Response.class));

        ExecutionContext processorOutput = processInstance.process(processInput);

        if (!node.requiredOutputs().stream().allMatch(key -> processorOutput.variables().containsKey(key))) {
            throw new IllegalStateException("A variable is missing!");
        }

        return processorOutput;
    }

}
