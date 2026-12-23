package io.descoped.dc.api.limits;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * What dc keeps of one budget of a host ({@code budget n per window}) between runs and restarts: the units spent that
 * still count in its window, by bucket, and the source's last word on what is left. Nothing of a request is in it.
 *
 * @param window     the length of the budget's window
 * @param fixed      whether its windows are fixed from midnight UTC, else rolling
 * @param first      when the first bucket of {@code units} starts
 * @param bucket     the length of a bucket: a sixtieth of the window (rolling), or the window (fixed)
 * @param units      the units spent in each bucket from the first, in order, each 0 or more
 * @param sourceLeft what the source last said is left, or {@code null} when it said nothing that holds
 * @param sourceAt   when it said it, or {@code null}
 * @param sourceEnds when its word ends (the budget renews), or {@code null}
 */
public record Spent(Duration window, boolean fixed, Instant first, Duration bucket, List<Long> units, Long sourceLeft,
                    Instant sourceAt, Instant sourceEnds) {

    /**
     * Checks what is kept.
     *
     * @throws NullPointerException     when the window, the first bucket, the bucket or the units are {@code null}, or
     *                                  the source's word is without its times
     * @throws IllegalArgumentException when the window or the bucket is not above zero, a count of units is below
     *                                  zero, or what is left is below zero
     */
    public Spent {
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(bucket, "bucket");
        units = List.copyOf(units);
        if (window.isNegative() || window.isZero() || bucket.isNegative() || bucket.isZero()) {
            throw new IllegalArgumentException("A stored budget has a window and a bucket above zero");
        }
        if (units.stream().anyMatch(count -> count < 0)) {
            throw new IllegalArgumentException("The stored units of a budget are 0 or more");
        }
        if (sourceLeft != null) {
            if (sourceLeft < 0) {
                throw new IllegalArgumentException("The remaining quota a source reports is 0 or more, not "
                        + sourceLeft);
            }
            Objects.requireNonNull(sourceAt, "sourceAt");
            Objects.requireNonNull(sourceEnds, "sourceEnds");
        }
    }
}
