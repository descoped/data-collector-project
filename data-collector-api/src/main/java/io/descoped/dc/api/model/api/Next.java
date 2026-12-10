package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Objects;

/**
 * A value read from an answer for what comes after it: the paging value of the next page of a {@link Feed}, or a
 * value of a {@link Login}, which its later requests and its headers read. With a whole number to add, written
 * {@code next page = jq '.page' + 1} (or {@code - 1}), the value is the query's whole number plus it; the query
 * giving nothing gives nothing.
 *
 * @param name  the name of the value
 * @param query the query that gives the value, on the answer
 * @param add   the whole number added to the query's value; {@code 0} for none, below {@code 0} for {@code -}
 */
public record Next(String name, Query query, long add) {

    /**
     * Creates the value.
     *
     * @param name  the name of the value
     * @param query the query
     * @param add   the whole number added
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Next {
        ModelCollections.name(name, "name");
        Objects.requireNonNull(query, "query");
    }

    /**
     * Creates the value of a query alone, with nothing added.
     *
     * @param name  the name of the value
     * @param query the query
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Next(String name, Query query) {
        this(name, query, 0);
    }
}
