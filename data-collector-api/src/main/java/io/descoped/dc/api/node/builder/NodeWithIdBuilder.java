package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;

/**
 * Base for the builders of flow nodes that have an id, by which other nodes refer to them.
 */
public abstract class NodeWithIdBuilder extends NodeBuilder {

    @JsonProperty
    String id;

    NodeWithIdBuilder(BuilderType type) {
        super(type);
    }

    String getId() {
        Objects.requireNonNull(id);
        return id;
    }

    void setId(String id) {
        this.id = id;
    }
}
