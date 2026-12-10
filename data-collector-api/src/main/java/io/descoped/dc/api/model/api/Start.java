package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Objects;

/**
 * The paging value of the first page of a {@link Feed}: a value, or what a query reads from the answer to a
 * {@code get} of a URL. Exactly one of the two is given: a value alone, or a URL with its query.
 *
 * @param name  the name of the paging value, which the feed's URL reads
 * @param value the value of the first page, or {@code null} when a request finds it
 * @param url   the URL of the {@code get} whose answer gives the value, or {@code null} for a value
 * @param query the query that reads the value from that answer, or {@code null} for a value
 */
public record Start(String name, Value value, Value url, Query query) {

    /**
     * Creates the start.
     *
     * @param name  the name of the paging value
     * @param value the value, or {@code null}
     * @param url   the URL of the request, or {@code null}
     * @param query the query of the request, or {@code null}
     * @throws NullPointerException     if the name is {@code null}
     * @throws IllegalArgumentException if the name is blank, or if not exactly one of a value and a URL with its
     *                                  query is given
     */
    public Start {
        ModelCollections.name(name, "name");
        if ((url == null) != (query == null)) {
            throw new IllegalArgumentException("the URL of a start and its query go together");
        }
        if ((value == null) == (url == null)) {
            throw new IllegalArgumentException("a start has a value, or a URL and a query, not both and not none");
        }
    }

    /**
     * The value of the first page.
     *
     * @param name  the name of the paging value
     * @param value the value
     * @return the start
     */
    public static Start of(String name, Value value) {
        return new Start(name, Objects.requireNonNull(value, "value"), null, null);
    }

    /**
     * The value that a query reads from the answer to a {@code get}.
     *
     * @param name  the name of the paging value
     * @param url   the URL
     * @param query the query
     * @return the start
     */
    public static Start get(String name, Value url, Query query) {
        return new Start(name, null, Objects.requireNonNull(url, "url"), Objects.requireNonNull(query, "query"));
    }

    /**
     * Whether a request finds the value.
     *
     * @return {@code true} for a URL with its query
     */
    public boolean isRequest() {
        return url != null;
    }

    /**
     * The name alone: the value and the URL may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Start[name=" + name + "]";
    }
}
