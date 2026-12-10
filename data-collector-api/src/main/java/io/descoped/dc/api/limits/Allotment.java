package io.descoped.dc.api.limits;

import java.time.Duration;
import java.util.Objects;

/**
 * The units of one budget of a host ({@code budget n per window}) that one instance of dc may spend while its
 * {@link Lease} holds, as a {@link HostStateStore} keeps it on the lease of the host's units key ({@code units <host>}).
 * What a store keeps it keeps as given; how many units an instance is granted is the host limiter's (dc's core).
 * Nothing of a request is in it.
 *
 * @param window  the length of the budget's window
 * @param fixed   whether its windows are fixed from midnight UTC, else rolling
 * @param granted the units the instance may spend until its lease is renewed or ends, 0 or more; while the lease
 *                holds they count against the budget as if spent, and once it ended without a renewal they count as
 *                spent
 * @param spent   the units the instance reported spent at the renewal that granted them (what it spent of its last
 *                allotment), 0 or more
 * @param wants   the units the instance could use in a lease period, or {@code null} when its allotment held an
 *                attempt back (it could use as many as it gets)
 */
public record Allotment(Duration window, boolean fixed, long granted, long spent, Long wants) {

    /**
     * Checks the allotment.
     *
     * @throws NullPointerException     when the window is {@code null}
     * @throws IllegalArgumentException when the window is not above zero, or a number is below zero
     */
    public Allotment {
        Objects.requireNonNull(window, "window");
        if (window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("An allotment's window is above zero");
        }
        if (granted < 0 || spent < 0 || (wants != null && wants < 0)) {
            throw new IllegalArgumentException("An allotment's numbers are not negative");
        }
    }
}
