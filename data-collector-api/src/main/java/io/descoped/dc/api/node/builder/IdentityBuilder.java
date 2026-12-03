package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Base for the builders of identities in the security configuration; each identity has an id.
 */
public abstract class IdentityBuilder extends LeafNodeBuilder {

    @JsonProperty
    String id;

    IdentityBuilder(BuilderType type, String id) {
        super(type);
        this.id = id;
    }
}
