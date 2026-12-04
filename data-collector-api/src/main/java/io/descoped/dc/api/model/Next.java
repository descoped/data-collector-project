package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A step that gives a variable its value for the next page: the later steps of the page function and the
 * {@link Paginate}'s condition read it.
 *
 * @param name  the variable's name
 * @param query the query that gives the value, on the response
 */
public record Next(String name, Query query) implements Step {

    /**
     * Creates the step.
     *
     * @param name  the variable's name
     * @param query the query
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Next {
        ModelCollections.name(name, "name");
        Objects.requireNonNull(query, "query");
    }

    /**
     * {@code Next}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Next";
    }
}
