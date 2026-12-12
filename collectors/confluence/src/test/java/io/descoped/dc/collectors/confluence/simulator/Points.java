package io.descoped.dc.collectors.confluence.simulator;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * The quota of points of the gateway, after Atlassian's rate limiting documentation for Confluence Cloud as the design
 * reads it: a request costs 1 point and 1 more for each object it gives, the quota is one pool for an hour of the
 * simulator's clock that ends at the top of the hour, and a request over it is refused with {@code 429} and a
 * {@code Retry-After} in seconds until the next hour begins, every request after it too. The names of the headers of
 * the refusal are the design's reading of that page, their values made up. The pool is unlimited until a test sets it.
 */
public final class Points {

    private final SimulatedClock clock;
    private long budget = Long.MAX_VALUE;
    private long used;
    private long total;
    private boolean refusing;
    private boolean hourEndsAtRefusal;
    private Instant window;

    Points(SimulatedClock clock) {
        this.clock = clock;
        this.window = start(clock.now());
    }

    /**
     * What a refusal tells.
     *
     * @param retryAfterSeconds the seconds to the top of the next hour
     * @param limit             the pool of the hour
     * @param resetAt           the top of the next hour
     */
    public record Refusal(long retryAfterSeconds, long limit, Instant resetAt) {
    }

    private static Instant start(Instant time) {
        return time.truncatedTo(ChronoUnit.HOURS);
    }

    /**
     * Sets the pool of an hour.
     *
     * @param points the points
     */
    public synchronized void budget(long points) {
        this.budget = points;
    }

    /**
     * Makes the hour end where a request is refused: the simulator's clock goes to the top of the next hour, as it does
     * for a client that waits the {@code Retry-After}, so that a test does not depend on how fast the run is (a clock that
     * stands still is moved by nothing else). The
     * client still waits the seconds the refusal tells.
     *
     * @param value {@code true} for an hour that ends at the refusal
     */
    public synchronized void hourEndsAtRefusal(boolean value) {
        this.hourEndsAtRefusal = value;
    }

    /**
     * The points the current hour has used.
     *
     * @return the points
     */
    public synchronized long used() {
        roll();
        return used;
    }

    /**
     * The points taken since the last {@link #reset}, in whatever hours.
     *
     * @return the points
     */
    public synchronized long total() {
        return total;
    }

    /**
     * Back to an unlimited pool and nothing used.
     */
    public synchronized void reset() {
        budget = Long.MAX_VALUE;
        used = 0;
        total = 0;
        refusing = false;
        hourEndsAtRefusal = false;
        window = start(clock.now());
    }

    /**
     * Takes the points of one request, or refuses it.
     *
     * @param cost the points of the request
     * @return the refusal, or {@code null} when the request is taken
     */
    synchronized Refusal take(long cost) {
        roll();
        if (refusing || used + cost > budget) {
            refusing = true;
            Instant resetAt = window.plus(1, ChronoUnit.HOURS);
            long seconds = Math.max(1, (Duration.between(clock.now(), resetAt).toMillis() + 999) / 1000);
            if (hourEndsAtRefusal) {
                clock.moveTo(resetAt);
            }
            return new Refusal(seconds, budget, resetAt);
        }
        used += cost;
        total += cost;
        return null;
    }

    /**
     * The points left in the current hour.
     *
     * @return the points
     */
    synchronized long remaining() {
        roll();
        return budget == Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0, budget - used);
    }

    private void roll() {
        Instant now = start(clock.now());
        if (!now.equals(window)) {
            window = now;
            used = 0;
            refusing = false;
        }
    }
}
