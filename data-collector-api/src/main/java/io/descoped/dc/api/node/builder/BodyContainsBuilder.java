package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.Query;

/**
 * Builds a {@link BodyContains} predicate, which holds when a query of the response body gives a given string.
 */
public class BodyContainsBuilder extends ResponsePredicateBuilder {

    QueryBuilder queryBuilder;
    String equalToStringLiteral;

    /**
     * Creates the builder.
     *
     * @param queryBuilder         the query that reads a string from the response body
     * @param equalToStringLiteral the string the query's result must equal
     */
    public BodyContainsBuilder(QueryBuilder queryBuilder, String equalToStringLiteral) {
        this.queryBuilder = queryBuilder;
        this.equalToStringLiteral = equalToStringLiteral;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    public <R extends Base> R build(BuildContext buildContext) {
        Query query = queryBuilder.build(buildContext);
        return (R) new BodyContains(query, equalToStringLiteral);
    }

}
