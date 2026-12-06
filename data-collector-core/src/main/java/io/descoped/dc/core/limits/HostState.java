package io.descoped.dc.core.limits;

import java.time.Duration;

/**
 * What the limiter holds for one host now, as the health and the metrics show it: no URL, no header, no body.
 *
 * @param host     the host, in lower case
 * @param limit    the most attempts in flight at once
 * @param inFlight the attempts in flight
 * @param waiting  the attempts waiting for a place or a start time
 * @param spacing  the time between two starts
 * @param pause    how long the host is still paused; zero when it is not
 * @param block    the block in force, or {@code null}
 * @param runs     the runs that use the host
 */
public record HostState(String host, int limit, int inFlight, int waiting, Duration spacing, Duration pause,
                        BlockState block, int runs) {

    /**
     * A block in force.
     *
     * @param why    what the block was told by: {@code BLOCKED} (a challenge or a stub page) or {@code REFUSED}
     *               (refusals in a window)
     * @param endsIn how long until its cool-down ends; zero for a last block
     * @param last   whether it ends the run's work on the host: it never lifts in the run
     * @param count  the how many-th block of the host
     */
    public record BlockState(String why, Duration endsIn, boolean last, int count) {
    }
}
