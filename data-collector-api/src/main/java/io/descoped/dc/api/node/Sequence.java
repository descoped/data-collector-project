package io.descoped.dc.api.node;

/**
 * A node that splits the response into a list and gives the expected position of each item.
 *
 * @param splitToListQuery the query that splits the response into a list
 * @param expectedQuery    the query that gives an item's position
 */
public record Sequence(Query splitToListQuery, Query expectedQuery) implements Node {
}
