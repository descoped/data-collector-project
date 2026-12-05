package io.descoped.dc.core.engine;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.model.ProcessStep;

import java.util.Map;
import java.util.function.Function;

/**
 * The {@code process} steps of a run. Each step gets a new processor of the name it gives, from the worker, which
 * never loads a class by a name from the specification. The processor is given the response of the step's function
 * and the variables the step sees; the variables it gives back are variables of the later steps of the function, in
 * the frame the step runs in. The step fails when a name it yields is not among them.
 */
final class Processes {

    private final Function<String, Processor> processors;

    Processes(Function<String, Processor> processors) {
        this.processors = processors;
    }

    /**
     * Runs a {@code process} step.
     *
     * @param step  the step
     * @param frame the frame it runs in, whose variables get what the processor gives back
     * @throws IllegalStateException when the processor gives back no map, or a name the step yields is not among the
     *                               variables it gives back
     */
    void run(ProcessStep step, Frame frame) {
        Processor processor = processors.apply(step.processor());
        Map<String, Object> output = processor.process(new Processor.Input(frame.response().response(),
                frame.variables()));
        if (output == null) {
            throw new IllegalStateException("The processor " + step.processor() + " gave no variables: it returns a map,"
                    + " which may be empty");
        }
        if (!step.yields().stream().allMatch(output::containsKey)) {
            throw new IllegalStateException("A variable is missing!");
        }
        frame.variables().putAll(output);
    }
}
