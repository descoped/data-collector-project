package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * One answer of a host, as the controller is told it. The times are on the clock the controller is given its
 * {@code now} on.
 *
 * @param sentAtNanos        when the attempt was sent
 * @param firstByteNanos     when the first byte of its answer came, or its failure was seen; not before
 *                           {@code sentAtNanos}
 * @param outcome            what the answer was
 * @param retryAfter         the wait the answer's {@code Retry-After} asked for, if it had one
 * @param inFlightWhenSent   how many attempts to the host were in flight when it was sent, itself included; at least 1
 * @param generationWhenSent the {@link Decision#generation()} in force when it was sent; an answer to an attempt sent
 *                           before the last cut reports the load before it, and does not cut again
 * @param timed              whether its latency measures the host: {@code false} for a request that runs under the
 *                           place of another attempt (a script of a page a browser renders), whose outcome counts (a
 *                           pause, a cut, a block) but whose latency enters neither a window nor the baseline, as it
 *                           measures a page's small resources and not the host's answer to an attempt of its own
 */
public record Sample(long sentAtNanos, long firstByteNanos, Outcome outcome, Optional<Duration> retryAfter,
                     int inFlightWhenSent, long generationWhenSent, boolean timed) {

    /**
     * Checks a sample.
     *
     * @param sentAtNanos        when the attempt was sent
     * @param firstByteNanos     when the first byte of its answer came, or its failure was seen
     * @param outcome            what the answer was
     * @param retryAfter         the wait its {@code Retry-After} asked for, if it had one
     * @param inFlightWhenSent   the attempts in flight when it was sent, itself included
     * @param generationWhenSent the generation in force when it was sent
     * @param timed              whether its latency measures the host
     * @throws NullPointerException     when the outcome or the {@code Retry-After} is {@code null}
     * @throws IllegalArgumentException when the first byte is before the send, nothing was in flight or the generation
     *                                  is negative
     */
    public Sample {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(retryAfter, "retryAfter");
        if (firstByteNanos - sentAtNanos < 0) {
            throw new IllegalArgumentException("The first byte of a response cannot arrive before"
                    + " its attempt was sent");
        }
        if (inFlightWhenSent < 1) {
            throw new IllegalArgumentException("An attempt in flight counts itself: at least 1, not " + inFlightWhenSent);
        }
        if (generationWhenSent < 0) {
            throw new IllegalArgumentException("A generation is not negative: " + generationWhenSent);
        }
    }

    /**
     * A sample of an attempt that holds a place of its own, whose latency measures the host.
     *
     * @param sentAtNanos        when the attempt was sent
     * @param firstByteNanos     when the first byte of its answer came, or its failure was seen
     * @param outcome            what the answer was
     * @param retryAfter         the wait its {@code Retry-After} asked for, if it had one
     * @param inFlightWhenSent   the attempts in flight when it was sent, itself included
     * @param generationWhenSent the generation in force when it was sent
     */
    public Sample(long sentAtNanos, long firstByteNanos, Outcome outcome, Optional<Duration> retryAfter,
                  int inFlightWhenSent, long generationWhenSent) {
        this(sentAtNanos, firstByteNanos, outcome, retryAfter, inFlightWhenSent, generationWhenSent, true);
    }

    /**
     * The latency of the answer to its first byte.
     *
     * @return the latency, in nanoseconds
     */
    long latencyNanos() {
        return firstByteNanos - sentAtNanos;
    }
}
