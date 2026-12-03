package io.descoped.dc.api.node;

import io.descoped.dc.api.Processor;

import java.util.Set;

/**
 * A node that runs a {@link Processor} on the current context. It names the processor and holds no class: the engine
 * finds the class by the name, among the {@link io.descoped.dc.api.ProcessorProvider}s and the classes registered on
 * the worker, and never loads a class by a name.
 */
public interface Process extends Node {

    /**
     * The processor's name: the name of its {@link io.descoped.dc.api.ProcessorProvider}, or, for a node built in
     * Java from a class that no provider registers, the class's qualified name.
     *
     * @return the name
     */
    String processor();

    /**
     * The variables the processor is required to output; the node fails if the output lacks any of them.
     *
     * @return the variable names
     */
    Set<String> requiredOutputs();

}
