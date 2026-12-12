package io.descoped.dc.collectors.confluence.simulator;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * The simulator's clock: the machine's, moved by an offset a test sets, so that a test can stand just before the top of
 * an hour (the quota's window) and see the hour end after a wait of seconds. It runs on from the instant it was set to, or stands still at an
 * instant a test gives it ({@link #stand}). It is the worker's clock too ({@code WorkerBuilder.clock}), so the time a
 * pass of a listing starts at is the simulator's, and a change a test makes is before or after it as the test says.
 */
public final class SimulatedClock extends Clock {

    private volatile Duration offset = Duration.ZERO;
    private volatile Instant standing;

    public SimulatedClock() {
    }

    /**
     * The simulator's time now.
     *
     * @return the instant
     */
    public Instant now() {
        Instant still = standing;
        return still != null ? still : Instant.now().plus(offset);
    }

    @Override
    public Instant instant() {
        return now();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException("The simulator's clock is in UTC");
    }

    /**
     * Sets the time now; the clock runs on from it.
     *
     * @param instant the instant that is now
     */
    public void set(Instant instant) {
        standing = null;
        offset = Duration.between(Instant.now(), instant);
    }

    /**
     * Sets the time now and stops the clock there: it stays at the instant until a test moves it, so that no wall
     * time decides what a test sees.
     *
     * @param instant the instant that is now, and stays so
     */
    public void stand(Instant instant) {
        standing = instant;
    }

    /**
     * Moves the clock to an instant and keeps it as it was: still when it stood still, running on when it ran.
     *
     * @param instant the instant that is now
     */
    void moveTo(Instant instant) {
        if (standing != null) {
            standing = instant;
        } else {
            set(instant);
        }
    }

    /**
     * Gives back the machine's own time.
     */
    public void reset() {
        standing = null;
        offset = Duration.ZERO;
    }
}
