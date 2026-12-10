package io.descoped.dc.api.model.api;

import java.time.Duration;
import java.util.Objects;

/**
 * A budget of a host, a line of its block of limits: <code>budget 65000 per 1h fixed</code>. At most so many units of
 * the source (points, resource units, requests) in any window of the length, or, when it is fixed, in each window
 * that starts at a multiple of the length from midnight UTC. A request costs 1 unit unless a {@link Cost} line says
 * otherwise. dc's host limiter spends the units evenly, and keeps what was spent across tasks and restarts.
 *
 * @param units  the units of a window, from 1
 * @param window the window, longer than zero; whether it is whole minutes from 1m to 24h is for the checks
 * @param fixed  whether its windows are fixed from midnight UTC, else rolling
 * @param left   where an answer says what is left of the budget ({@code left from}), or {@code null}
 * @param renews where an answer says when the budget renews ({@code renews from}), or {@code null}
 */
public record UnitBudget(int units, Duration window, boolean fixed, HeaderRead left, Renews renews) {

    /**
     * Creates the budget.
     *
     * @param units  the units of a window
     * @param window the window
     * @param fixed  whether its windows are fixed
     * @param left   where an answer says what is left, or {@code null}
     * @param renews where an answer says when it renews, or {@code null}
     * @throws NullPointerException     if the window is {@code null}
     * @throws IllegalArgumentException if the units are fewer than 1, or the window is not longer than zero
     */
    public UnitBudget {
        if (units < 1) {
            throw new IllegalArgumentException("units is less than 1: " + units);
        }
        Objects.requireNonNull(window, "window");
        if (window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("window is not longer than zero: " + window);
        }
    }

    /**
     * When an answer says the budget renews: the header it is read from, and how the time is written.
     *
     * @param from the header
     * @param form how the time is written
     */
    public record Renews(HeaderRead from, Form form) {

        /**
         * Creates the line.
         *
         * @param from the header
         * @param form how the time is written
         * @throws NullPointerException if a part is {@code null}
         */
        public Renews {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(form, "form");
        }

        /**
         * How an answer writes when a budget renews.
         */
        public enum Form {
            /**
             * Seconds from the answer.
             */
            SECONDS,
            /**
             * Seconds since the epoch.
             */
            EPOCH_SECONDS,
            /**
             * A date: ISO 8601, or an HTTP date.
             */
            DATE
        }
    }
}
