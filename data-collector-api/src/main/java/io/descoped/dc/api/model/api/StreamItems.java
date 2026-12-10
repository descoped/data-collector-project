package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;

import java.util.Objects;

/**
 * A query that splits a large response into its items while it is read, without reading it whole first.
 *
 * @param format the format of the response
 */
public record StreamItems(StreamFormat format) implements Query {

    /**
     * Creates the query.
     *
     * @param format the format of the response
     * @throws NullPointerException if the format is {@code null}
     */
    public StreamItems {
        Objects.requireNonNull(format, "format");
    }
}
