package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;

import java.util.Objects;

/**
 * The cost of an attempt to a host in units of its budgets, a line of its block of limits: <code>cost 1 plus 1 per
 * item jq '.results[]'</code>, <code>cost 2 for get "/v1/pages/*"</code>. The first line that holds for an attempt, in
 * the order written, gives its cost; an attempt no line holds for costs 1.
 *
 * @param units   the units spent before the attempt starts, 0 or more
 * @param reading what the answer adds or tells, or {@code null} when the cost is fixed
 * @param method  the method the line holds for, in lower case ({@code get}, {@code head}, {@code post}, {@code put}
 *                or {@code delete}), or {@code null} for any
 * @param path    the path the line holds for, as written: {@code *} is any characters within one segment,
 *                {@code **} the rest of the path; or {@code null} for every path
 */
public record Cost(int units, CostReading reading, String method, String path) {

    /**
     * Creates the line.
     *
     * @param units   the units spent before the attempt starts
     * @param reading what the answer adds or tells, or {@code null}
     * @param method  the method, or {@code null}
     * @param path    the path, or {@code null}
     * @throws IllegalArgumentException if the units are below zero, or a method is given without a path
     */
    public Cost {
        if (units < 0) {
            throw new IllegalArgumentException("units is below zero: " + units);
        }
        if (method != null && path == null) {
            throw new IllegalArgumentException("a method goes with a path");
        }
    }

    /**
     * What the answer of an attempt does to its cost.
     */
    public sealed interface CostReading permits PerItem, Told {
    }

    /**
     * So many units for each item a query splits the answer into, added when the answer is in: <code>plus 1 per item
     * jq '.results[]'</code>.
     *
     * @param units the units of an item, 0 or more
     * @param query the query, as {@code items} splits an answer
     */
    public record PerItem(int units, Query query) implements CostReading {

        /**
         * Creates the reading.
         *
         * @param units the units of an item
         * @param query the query
         * @throws NullPointerException     if the query is {@code null}
         * @throws IllegalArgumentException if the units are below zero
         */
        public PerItem {
            if (units < 0) {
                throw new IllegalArgumentException("units is below zero: " + units);
            }
            Objects.requireNonNull(query, "query");
        }
    }

    /**
     * The whole number an answer gives, in place of the fixed cost: <code>or header "X-Cost"</code>, <code>or jq
     * '.data.rateLimit.cost'</code>.
     *
     * @param read where the number is
     */
    public record Told(NumberRead read) implements CostReading {

        /**
         * Creates the reading.
         *
         * @param read where the number is
         * @throws NullPointerException if it is {@code null}
         */
        public Told {
            Objects.requireNonNull(read, "read");
        }
    }

    /**
     * Where an answer gives a number.
     */
    public sealed interface NumberRead permits HeaderNumber, BodyNumber {
    }

    /**
     * A whole number in a header of the answer.
     *
     * @param header the name of the header
     */
    public record HeaderNumber(String header) implements NumberRead {

        /**
         * Creates the read.
         *
         * @param header the name of the header
         * @throws NullPointerException     if it is {@code null}
         * @throws IllegalArgumentException if it is blank
         */
        public HeaderNumber {
            io.descoped.dc.api.model.core.ModelCollections.name(header, "header");
        }
    }

    /**
     * A whole number a query of the answer gives.
     *
     * @param query the query
     */
    public record BodyNumber(Query query) implements NumberRead {

        /**
         * Creates the read.
         *
         * @param query the query
         * @throws NullPointerException if it is {@code null}
         */
        public BodyNumber {
            Objects.requireNonNull(query, "query");
        }
    }
}
