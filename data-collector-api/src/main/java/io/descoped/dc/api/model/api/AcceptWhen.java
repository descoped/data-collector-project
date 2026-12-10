package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * The part of an {@link Accept} that reads the response body: the response is accepted when the query gives one of
 * the values.
 *
 * @param query  the query, on the response body
 * @param values the values, as written, of which the query's result must equal one; at least one
 */
public record AcceptWhen(Query query, List<String> values) {

    /**
     * Creates the part, with an unmodifiable copy of its values, in the order given.
     *
     * @param query  the query
     * @param values the values
     * @throws NullPointerException     if the query or the values are {@code null}, or the values hold {@code null}
     * @throws IllegalArgumentException if there are no values
     */
    public AcceptWhen {
        Objects.requireNonNull(query, "query");
        values = ModelCollections.list(values, "values");
        if (values.isEmpty()) {
            throw new IllegalArgumentException("values is empty");
        }
    }
}
