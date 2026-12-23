package io.descoped.dc.core.limits;

import java.io.Serial;
import java.time.Duration;

/**
 * A request whose units of a budget of its host would not come free within {@code data.collector.limits.budget-wait},
 * or never could (its cost is above the budget): it is not sent, and the run's work on the host has ended, as at its
 * last block, so every later request of the run to the host fails at once, with the same message. The message names
 * the host and the budget, never a URL with its query, a header or a body.
 */
public final class HostBudgetSpentException extends HostBlockedException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * A request refused because a budget of its host is spent: the one that ends the run's work on the host.
     *
     * @param host the host, in lower case
     * @param what what is spent, in words: {@code its budget per 1h}
     * @param wait how long it would wait for its units, or {@code null} when they never come free (its cost is above
     *             the budget)
     */
    public HostBudgetSpentException(String host, String what, Duration wait) {
        super(host, "The host " + host + ": " + what + " is spent" + reason(wait)
                + ", so the run's work on the host has ended");
    }

    /**
     * A later request of a run whose work on the host a budget ended.
     *
     * @param host    the host, in lower case
     * @param message the message of the request that ended it
     */
    public HostBudgetSpentException(String host, String message) {
        super(host, message);
    }

    private static String reason(Duration wait) {
        if (wait == null) {
            return ": the request costs more units than the budget has";
        }
        return ": its units become available in " + Math.max(1, wait.toSeconds()) + " seconds, later than"
                + " data.collector.limits.budget-wait allows";
    }
}
