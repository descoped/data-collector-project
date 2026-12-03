package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Base for the builders of HTTP operation nodes (get, post, put, delete), which have an id and a URL.
 */
public abstract class OperationBuilder extends NodeWithIdBuilder {

    @JsonProperty
    String url;

    OperationBuilder(BuilderType type) {
        super(type);
    }
}
