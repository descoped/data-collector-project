package io.descoped.dc.collectors.confluence;

import java.time.Duration;
import java.time.Instant;

/**
 * The simulator's clock: the machine's, moved by an offset a test sets, so that a test can stand just before the top of
 * an hour (the quota's window) and see the hour end after a wait of seconds. It runs on from the instant it was set to.
 */
public final class SimulatedClock {

    private volatile Duration offset = Duration.ZERO;

    SimulatedClock() {
    }

    /**
     * The simulator's time now.
     *
     * @return the instant
     */
    public Instant now() {
        return Instant.now().plus(offset);
    }

    /**
     * Sets the time now; the clock runs on from it.
     *
     * @param instant the instant that is now
     */
    public void set(Instant instant) {
        offset = Duration.between(Instant.now(), instant);
    }

    /**
     * Gives back the machine's own time.
     */
    public void reset() {
        offset = Duration.ZERO;
    }
}
