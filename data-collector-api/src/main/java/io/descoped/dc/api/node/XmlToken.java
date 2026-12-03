package io.descoped.dc.api.node;

/**
 * A query that splits an XML body, buffered in a file, into entries by streaming its tokens.
 */
public record XmlToken() implements Query {
}
