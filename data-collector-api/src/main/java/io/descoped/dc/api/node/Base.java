package io.descoped.dc.api.node;

/**
 * The supertype of every node of a specification: flow nodes, queries, conditions and the other parts. A node is
 * data: what a node does is decided by the engine that runs it.
 * <p>
 * The families are sealed: each kind is a record of this package, and each family interface permits exactly its
 * kinds, so a switch over a family is checked to be complete.
 */
public sealed interface Base permits Node, Leaf, Query, Condition {

    /**
     * The node's kind: the simple name of its record, such as {@code Get}, {@code Paginate} or {@code JqPath}.
     *
     * @return the kind
     */
    default String kind() {
        return getClass().getSimpleName();
    }
}
