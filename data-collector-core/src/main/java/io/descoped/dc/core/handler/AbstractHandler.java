package io.descoped.dc.core.handler;

import io.descoped.dc.api.Execution;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Value;
import io.descoped.dc.core.executor.SpecificationRun;

/**
 * The base of every handler: the execution of one node of a specification.
 *
 * @param <N> the type of node the handler executes
 */
public abstract class AbstractHandler<N extends Base> implements Execution {

    /**
     * The node this handler executes.
     */
    protected final N node;

    /**
     * Creates a handler for a node.
     *
     * @param node the node to execute
     * @throws IllegalStateException if the node is a {@code Node} and this handler does not extend
     *                               {@code AbstractNodeHandler}
     */
    protected AbstractHandler(N node) {
        if (node instanceof Node && !(this instanceof AbstractNodeHandler)) {
            throw new IllegalStateException(node.getClass() + " is of type Node and should inherit AbstractNodeHandler and successor should invoke super.execute(input) in order to guarantee a configured context!");
        }
        this.node = node;
    }

    // the text of a template or an expression; null when there is none
    static String text(Value value) {
        return value == null ? null : value.text();
    }

    // the run's topic: the worker's, or else the specification's; null for a node run without a worker
    static String topic(ExecutionContext context) {
        SpecificationRun run = context.services().get(SpecificationRun.class);
        return run == null ? null : run.topic();
    }

    // lays the specification's context under the node's; a node run without a worker has no specification to read
    ExecutionContext configureContext(ExecutionContext context) {
        if (!(node instanceof Node)) {
            throw new IllegalStateException("You are not allowed to configure a context for node type: " + NodeKinds.kindOf(node.getClass()).getName());
        }
        SpecificationRun run = context.services().get(SpecificationRun.class);
        return run == null ? context : run.configure(context);
    }

}
