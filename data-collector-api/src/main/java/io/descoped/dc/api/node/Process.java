package io.descoped.dc.api.node;

import io.descoped.dc.api.Processor;

import java.util.Set;

/**
 * A node that runs a {@link Processor} on the current context. It names the processor and holds no class: the engine
 * finds the class by the name, among the {@link io.descoped.dc.api.ProcessorProvider}s and the classes registered on
 * the worker, and never loads a class by a name.
 *
 * @param processor       the processor's name: the name of its {@link io.descoped.dc.api.ProcessorProvider}, or, for
 *                        a node built in Java from a class that no provider registers, the class's qualified name
 * @param requiredOutputs the variables the processor is required to output, in the order given; the node fails if the
 *                        output lacks any of them
 */
public record Process(String processor, Set<String> requiredOutputs) implements Node {

    /**
     * Creates the node, with an unmodifiable copy of its required outputs, in the order given.
     *
     * @param processor       the processor's name
     * @param requiredOutputs the variables the processor is required to output
     */
    public Process {
        requiredOutputs = NodeCollections.set(requiredOutputs);
    }
}
