package io.descoped.dc.api.node.builder;

/**
 * Base for the builders of identities in the security configuration; each identity has an id.
 */
public abstract class IdentityBuilder extends LeafNodeBuilder {

    String id;

    IdentityBuilder(String id) {
        this.id = id;
    }
}
