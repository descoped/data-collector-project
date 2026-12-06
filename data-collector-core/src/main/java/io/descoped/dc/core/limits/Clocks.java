package io.descoped.dc.core.limits;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.function.LongSupplier;

/**
 * The two clocks of the limiter: the monotonic one its decisions are taken on ({@code System.nanoTime()} in a run),
 * and the wall clock what it keeps is written in, which outlives the JVM. A time on one is told on the other by the
 * distance from now on both.
 *
 * @param nanos the monotonic clock, in nanoseconds
 * @param wall  the wall clock
 */
record Clocks(LongSupplier nanos, InstantSource wall) {

    /**
     * The clocks of a run: {@code System.nanoTime()} and the system's wall clock.
     */
    static final Clocks SYSTEM = new Clocks(System::nanoTime, InstantSource.system());

    /**
     * The monotonic time now.
     *
     * @return in nanoseconds
     */
    long now() {
        return nanos.getAsLong();
    }

    /**
     * A monotonic time on the wall clock.
     *
     * @param at the time, in nanoseconds
     * @return the instant
     */
    Instant wallOf(long at) {
        return wall.instant().plusNanos(at - nanos.getAsLong());
    }

    /**
     * A wall time on the monotonic clock: a time more than about 100 years away is taken as 100 years away, so the
     * distance never overflows.
     *
     * @param at the instant
     * @return the time, in nanoseconds
     */
    long nanosOf(Instant at) {
        long now = nanos.getAsLong();
        Duration distance = Duration.between(wall.instant(), at);
        long most = Duration.ofDays(36_500).toNanos();
        long nanosAway;
        if (distance.compareTo(Duration.ofNanos(most)) > 0) {
            nanosAway = most;
        } else if (distance.compareTo(Duration.ofNanos(-most)) < 0) {
            nanosAway = -most;
        } else {
            nanosAway = distance.toNanos();
        }
        return now + nanosAway;
    }
}
