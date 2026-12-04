package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Query;
import io.descoped.dc.api.node.RegEx;

/**
 * Builds a {@link RegEx} query, which applies a regular expression to the string another query gives.
 */
public class RegExBuilder extends QueryBuilder {

    QueryBuilder queryBuilder;
    String expression;

    /**
     * Creates the builder.
     *
     * @param queryBuilder the query whose result the regular expression is applied to
     * @param expression   the regular expression
     */
    public RegExBuilder(QueryBuilder queryBuilder, String expression) {
        this.queryBuilder = queryBuilder;
        this.expression = expression;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        Query query = queryBuilder.build(buildContext);
        return (R) new RegEx(query, expression);
    }
}
