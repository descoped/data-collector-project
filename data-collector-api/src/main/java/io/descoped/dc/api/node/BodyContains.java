package io.descoped.dc.api.node;

/**
 * A response predicate that is true when a query on the response body gives a string literal.
 *
 * @param query                the query on the response body
 * @param equalToStringLiteral the string the query's result must equal
 */
public record BodyContains(Query query, String equalToStringLiteral) implements ResponsePredicate {
}
