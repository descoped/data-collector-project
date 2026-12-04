package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;

/**
 * Base for the builders of leaf nodes: nodes without children, such as configuration, identities, request bodies
 * and response predicates.
 */
public abstract class LeafNodeBuilder {

    LeafNodeBuilder() {
    }

    /**
     * Successor is responsible for its own creation and must add itself to nodeInstanceById.
     * Lazy initialization is done through nodeBuilderById.
     *
     * @param <R>          the node type the caller expects
     * @param buildContext the context of builders and node instances of this build
     * @return the node
     */
    public abstract <R extends Base> R build(BuildContext buildContext);

    /**
     * Builds the node with an empty {@link BuildContext}.
     *
     * @param <R> the node type the caller expects
     * @return the node
     */
    public <R extends Base> R build() {
        return build(BuildContext.empty());
    }
}
