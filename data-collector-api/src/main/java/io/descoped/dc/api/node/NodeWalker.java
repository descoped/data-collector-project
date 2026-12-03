package io.descoped.dc.api.node;

import io.descoped.dc.api.Specification;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Visits the flow nodes a function of a {@link Specification} reaches, through the specification's function table.
 * <p>
 * The walk is depth first, in pre-order: a node is visited, then the nodes under it, in the order the node gives them.
 * The nodes under a node are the steps of an {@link Operation} ({@code Get}, {@code Post}, {@code Put},
 * {@code Delete}), of a {@link Parallel} and of a {@link ForEach}, the targets of a {@link Paginate}, and for an
 * {@link Execute} the function it names, looked up by id in the function table. Every other node has none.
 * <p>
 * Each function is visited once, the first time the walk reaches it; an {@code Execute} of a function already visited
 * is visited itself, and the walk does not go into the function again. Functions are told apart by their id, never by
 * the nodes' {@code equals}, so the walk ends also on functions that execute each other in a cycle (which
 * {@link io.descoped.dc.api.node.builder.SpecificationBuilder#end()} refuses). A node that is not a function is visited
 * each time the walk meets it.
 */
public final class NodeWalker {

    private final Map<String, Node> functions;
    private final Consumer<? super Node> visitor;
    private final Set<String> visitedFunctionIds = new HashSet<>();

    private NodeWalker(Map<String, Node> functions, Consumer<? super Node> visitor) {
        this.functions = functions;
        this.visitor = visitor;
    }

    /**
     * Visits the nodes the specification's start function reaches, the start function first.
     *
     * @param specification the specification
     * @param visitor       called once for each node visited, in the order of the walk
     * @throws IllegalArgumentException if the start function, or a function an {@code Execute} names, is not in the
     *                                  specification's function table
     */
    public static void walk(Specification specification, Consumer<? super Node> visitor) {
        Objects.requireNonNull(specification, "specification");
        walk(specification, specification.startFunctionId(), visitor);
    }

    /**
     * Visits the nodes a function of the specification reaches, the function first.
     *
     * @param specification the specification
     * @param functionId    the id of the function to start from
     * @param visitor       called once for each node visited, in the order of the walk
     * @throws IllegalArgumentException if the function, or a function an {@code Execute} names, is not in the
     *                                  specification's function table
     */
    public static void walk(Specification specification, String functionId, Consumer<? super Node> visitor) {
        Objects.requireNonNull(specification, "specification");
        Objects.requireNonNull(functionId, "functionId");
        Objects.requireNonNull(visitor, "visitor");
        new NodeWalker(specification.functions(), visitor).function(functionId);
    }

    private void function(String id) {
        if (!visitedFunctionIds.add(id)) {
            return;
        }
        Node function = functions.get(id);
        if (function == null) {
            throw new IllegalArgumentException("The specification has no function: " + id);
        }
        node(function);
    }

    private void node(Node node) {
        visitor.accept(node);
        switch (node) {
            case Operation operation -> nodes(operation.steps());
            case Parallel(_, _, List<Node> steps) -> nodes(steps);
            case ForEach(_, List<Node> steps) -> nodes(steps);
            case Paginate(_, _, List<Execute> targets, _, _, _, _) -> nodes(targets);
            case Execute(String executeId, _, _) -> function(executeId);
            case Sequence _, NextPage _, Process _, Console _, AddContent _, Publish _ -> {
                // no nodes under it
            }
        }
    }

    private void nodes(List<? extends Node> nodes) {
        for (Node node : nodes) {
            node(node);
        }
    }
}
