package io.descoped.dc.api.node;

// identifiable nodes
/**
 * A node with an id, that an {@link Execute} node can target.
 */
public sealed interface NodeWithId extends Node permits Operation, Paginate {

    /**
     * The node's id.
     *
     * @return the id
     */
    String id();

}
