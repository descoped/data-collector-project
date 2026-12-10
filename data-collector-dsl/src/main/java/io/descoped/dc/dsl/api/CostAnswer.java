package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;

/**
 * What the answer of an attempt does to its cost, in a <code>cost</code> line.
 */
public sealed interface CostAnswer permits CostAnswer.PerItem, CostAnswer.ToldByHeader, CostAnswer.ToldByQuery {

    /**
     * <code>plus units per item query</code>: so many units for each item the query gives.
     *
     * @param units the units of an item
     * @param query the query that splits the answer into items
     */
    record PerItem(IntegerLiteral units, Query query) implements CostAnswer {
    }

    /**
     * <code>or header "name"</code>: the whole number in that header, in place of the fixed cost.
     *
     * @param header the name of the header
     */
    record ToldByHeader(StringLiteral header) implements CostAnswer {
    }

    /**
     * <code>or query</code>: the whole number the query gives, in place of the fixed cost.
     *
     * @param query the query
     */
    record ToldByQuery(Query query) implements CostAnswer {
    }
}
