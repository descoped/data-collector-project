package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * What a source allows and how it speaks, for one host: the lines of a <code>limits</code> block of the source, for the
 * host of the source's URL, or of a <code>limits for "origin"</code> block, for the host of that origin
 * ({@link LimitsFor}). dc's host limiter holds the caps for every request of a run to the host, and reads the signals
 * in the answers of the host to the run's requests. How the limiter learns and backs off is dc's, never a text's.
 *
 * @param atOnce       the most requests to the host in flight at once ({@code at most n at once}), from 1, or
 *                     {@code null} for none
 * @param rate         the most requests to the host started in a time ({@code at most n per second}), or
 *                     {@code null} for none
 * @param startWith    how many requests at once the limiter starts the host at when it knows nothing of it yet
 *                     ({@code start with n at once}), from 1, or {@code null} for dc's start
 * @param busyWhen     the statuses the source answers to say "slow down", besides 429 and 503
 *                     ({@code busy when status n}), in the order written
 * @param blockedWhen  the statuses that mean the source has blocked dc ({@code blocked when status n}), in the order
 *                     written
 * @param blockedUnder the size in kilobytes (of 1024 bytes) under which a 2xx answer is a block page, not content
 *                     ({@code blocked when body under n KB}), from 1, or {@code null} for none
 * @param budgets      the budgets of units of the host ({@code budget n per window}), in the order written
 * @param costs        the costs of the attempts to the host in units of its budgets ({@code cost n ...}), in the
 *                     order written: the first that holds for an attempt gives its cost
 */
public record Limits(Integer atOnce, Rate rate, Integer startWith, List<Integer> busyWhen, List<Integer> blockedWhen,
                     Integer blockedUnder, List<UnitBudget> budgets, List<Cost> costs) {

    /**
     * The most kilobytes of {@code blocked when body under}: the size in bytes fits a whole number.
     */
    public static final int MOST_KILOBYTES = Integer.MAX_VALUE / 1024;

    /**
     * Creates the limits, with unmodifiable copies of the statuses.
     *
     * @param atOnce       the most requests in flight at once, or {@code null}
     * @param rate         the most requests in a time, or {@code null}
     * @param startWith    where the limiter starts, or {@code null}
     * @param busyWhen     the statuses that say "slow down"
     * @param blockedWhen  the statuses that say dc is blocked
     * @param blockedUnder the size under which an answer is a block page, or {@code null}
     * @param budgets      the budgets
     * @param costs        the costs
     * @throws NullPointerException     if a list is {@code null} or holds {@code null}
     * @throws IllegalArgumentException if a number is less than 1, the size is more than {@link #MOST_KILOBYTES}, or
     *                                  a status is not a status code
     */
    public Limits {
        atLeastOne(atOnce, "atOnce");
        atLeastOne(startWith, "startWith");
        atLeastOne(blockedUnder, "blockedUnder");
        if (blockedUnder != null && blockedUnder > MOST_KILOBYTES) {
            throw new IllegalArgumentException("blockedUnder is more than " + MOST_KILOBYTES + ": " + blockedUnder);
        }
        busyWhen = statuses(busyWhen, "busyWhen");
        blockedWhen = statuses(blockedWhen, "blockedWhen");
        budgets = ModelCollections.list(budgets, "budgets");
        costs = ModelCollections.list(costs, "costs");
    }

    /**
     * Whether the limits say nothing: an empty block.
     *
     * @return {@code true} when no line is there
     */
    public boolean isEmpty() {
        return atOnce == null && rate == null && startWith == null && busyWhen.isEmpty() && blockedWhen.isEmpty()
                && blockedUnder == null && budgets.isEmpty() && costs.isEmpty();
    }

    private static void atLeastOne(Integer value, String what) {
        if (value != null && value < 1) {
            throw new IllegalArgumentException(what + " is less than 1: " + value);
        }
    }

    private static List<Integer> statuses(List<Integer> statuses, String what) {
        List<Integer> copy = ModelCollections.list(statuses, what);
        copy.forEach(status -> StatusRange.check(status, what));
        return copy;
    }
}
