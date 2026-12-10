package io.descoped.dc.core.limits;

import io.descoped.dc.api.observer.LimitWindow;

import java.time.Duration;

/**
 * What the limiter tells about a host, through the run whose answer or whose start made it decide: a host is named
 * by its name alone, and why in words that hold no URL, no header value and no body. Every method does nothing by
 * default; an implementation is called on the run's threads, outside the gate's lock, and must not throw.
 */
public interface HostEvents {

    /**
     * Events that go nowhere.
     */
    HostEvents NONE = new HostEvents() {
    };

    /**
     * The most attempts at once to a host changed, from an answer of the host; a change the caps of the runs make is
     * not told.
     *
     * @param host the host
     * @param from the limit before
     * @param to   the limit now
     * @param why  why
     */
    default void limitChanged(String host, int from, int to, String why) {
    }

    /**
     * A window of the host's controller ended: what it saw (its answers, their latency, the baseline) and the limit
     * and spacing from its end. Told once, through the run whose attempt, answer, join or leave ended it, or, when a
     * renewal of a lease ended it, through the next of them: a window may be told later than it ended.
     *
     * @param host   the host
     * @param window the window
     */
    default void limitWindowEnded(String host, LimitWindow window) {
    }

    /**
     * A host is paused: no attempt to it starts for a while.
     *
     * @param host the host
     * @param wait how long from now
     * @param why  why
     */
    default void hostPaused(String host, Duration wait, String why) {
    }

    /**
     * A host blocked dc.
     *
     * @param host the host
     * @param why  why
     * @param last whether the block ends the run's work on the host
     */
    default void hostBlocked(String host, String why, boolean last) {
    }

    /**
     * An attempt waits for the units of a budget of the host to come free.
     *
     * @param host the host
     * @param wait how long it waits at most, as the budget says now
     * @param what the budget, in words
     */
    default void hostBudgetWaited(String host, Duration wait, String what) {
    }

    /**
     * A budget of the host ended the run's work there: its units would not come free within
     * {@code data.collector.limits.budget-wait}.
     *
     * @param host the host
     * @param what the budget, in words
     */
    default void hostBudgetEnded(String host, String what) {
    }

    /**
     * A failed attempt was not tried again: the host's retry budget is spent.
     *
     * @param host the host
     */
    default void retryRefused(String host) {
    }
}
