package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A value read from an answer for what comes after it: the paging value of the next page of a {@link Feed}, or a
 * value of a {@link Login}, which its later requests and its headers read.
 *
 * @param name  the name of the value
 * @param query the query that gives the value, on the answer
 */
public record Next(String name, Query query) {

    /**
     * Creates the value.
     *
     * @param name  the name of the value
     * @param query the query
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Next {
        ModelCollections.name(name, "name");
        Objects.requireNonNull(query, "query");
    }
}
