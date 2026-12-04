package io.descoped.dc.api.node.builder;

/**
 * Base for the builders of HTTP operation nodes (get, post, put, delete), which have an id and a URL.
 */
public abstract class OperationBuilder extends NodeWithIdBuilder {

    String url;

    OperationBuilder() {
    }
}
