package io.descoped.dc.api.node;

/**
 * A query that splits a JSON body, buffered in a file, into entries by streaming its tokens.
 */
public record JsonToken() implements Query {
}
