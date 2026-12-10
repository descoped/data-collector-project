package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;

import java.util.Objects;

/**
 * A carried value read by a query of the page where the pass ends, written {@code carry name = query}. A query that
 * finds nothing there fails the run.
 *
 * @param query the query
 */
public record CarryQuery(Query query) implements CarryValue {

    /**
     * Creates the value.
     *
     * @param query the query
     * @throws NullPointerException if the query is {@code null}
     */
    public CarryQuery {
        Objects.requireNonNull(query, "query");
    }
}
