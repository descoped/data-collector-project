package io.descoped.dc.api.node;

/**
 * A jq query on a JSON document.
 *
 * @param expression the jq query
 */
public record JqPath(String expression) implements Query {
}
