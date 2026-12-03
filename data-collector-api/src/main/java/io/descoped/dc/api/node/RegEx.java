package io.descoped.dc.api.node;

/**
 * A regular expression applied to the result of a sub-query.
 *
 * @param query      the sub-query whose result the regular expression is applied to
 * @param expression the regular expression
 */
public record RegEx(Query query, String expression) implements Query {
}
