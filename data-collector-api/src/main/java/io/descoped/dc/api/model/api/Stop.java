package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;

import java.util.Objects;

/**
 * What ends a {@link Feed} at a page: two values read from the page's answer, compared. The feed ends at the page when
 * the comparison holds. Two numbers compare as numbers, two texts as text, and two booleans only as equal or not.
 *
 * @param left       the query of the value on the left
 * @param comparison how the values compare
 * @param right      the query of the value on the right
 */
public record Stop(Query left, Comparison comparison, Query right) {

    /**
     * Creates the stop.
     *
     * @param left       the query of the left value
     * @param comparison the comparison
     * @param right      the query of the right value
     * @throws NullPointerException if a part is {@code null}
     */
    public Stop {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(comparison, "comparison");
        Objects.requireNonNull(right, "right");
    }

    /**
     * The comparison alone: a query may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Stop[" + comparison.sign() + "]";
    }
}
