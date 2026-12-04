package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Process;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Builds a {@link Process} node, which runs a {@link Processor} on the current response and returns the variables it
 * outputs.
 */
public class ProcessBuilder extends NodeBuilder {

    // a class from the Java DSL, or the name of a ProcessorProvider; the built node holds a name only
    Class<? extends Processor> processorClass;
    String processor;
    Set<String> requiredOutputs = new LinkedHashSet<>();

    /**
     * Creates the builder of a processor given by its class, for specifications built in Java.
     *
     * @param processorClass the processor's class
     * @throws NullPointerException if {@code processorClass} is {@code null}
     */
    public ProcessBuilder(Class<? extends Processor> processorClass) {
        this.processorClass = Objects.requireNonNull(processorClass, "processorClass");
    }

    /**
     * Creates the builder of a processor registered under a name ({@link ProcessorProvider}).
     *
     * @param processor the provider's name
     * @throws NullPointerException if {@code processor} is {@code null}
     */
    public ProcessBuilder(String processor) {
        this.processor = Objects.requireNonNull(processor, "processor");
    }

    /**
     * Adds a variable the processor is required to output.
     *
     * @param variable the variable's name
     * @return this builder
     */
    public ProcessBuilder output(String variable) {
        requiredOutputs.add(variable);
        return this;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        String name = processor != null ? processor : ProcessorProvider.nameOf(processorClass).orElse(processorClass.getName());
        return (R) new Process(name, requiredOutputs);
    }
}
