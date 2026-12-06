package io.descoped.dc.core.limits;

import java.time.Duration;

/**
 * What the limiter holds for one host now, as the health and the metrics show it: no URL, no header, no body. A host
 * the limiter has no gate for but a store of host state keeps is shown as kept: its limit, ceiling and block, nothing
 * in flight, no run.
 *
 * @param host     the host, in lower case
 * @param limit    the most attempts in flight at once
 * @param inFlight the attempts in flight
 * @param waiting  the attempts waiting for a place or a start time
 * @param spacing  the time between two starts
 * @param pause    how long the host is still paused; zero when it is not
 * @param block    the block in force, or {@code null}
 * @param runs     the runs that use the host
 * @param ended    those of them whose work on the host its blocks ended: each of their attempts there fails at once
 * @param ceiling  the most at once a block left, until it rises again ({@code data.collector.limits.forget}), or
 *                 {@code null} for none
 * @param stored    whether this is what a store keeps of a host the limiter has no gate for in memory
 * @param share     this instance's share of the host's budget at once, when instances of dc share a store of host
 *                  state: {@code 0} while it holds no part, or {@code null} when it holds the whole (or the share
 *                  divides only the spacing)
 * @param instances the instances of dc that hold a lease on the host's budget, this one included; 1 when it is alone
 * @param fallback  whether this instance could not renew its lease and holds the safe share (one at once)
 */
public record HostState(String host, int limit, int inFlight, int waiting, Duration spacing, Duration pause,
                        BlockState block, int runs, int ended, Integer ceiling, boolean stored, Integer share,
                        int instances, boolean fallback) {

    /**
     * A block in force.
     *
     * @param why    what the block was told by: {@code BLOCKED} (a challenge or a stub page) or {@code REFUSED}
     *               (refusals in a window)
     * @param endsIn how long until its cool-down ends
     * @param count  the how many-th block of the host
     */
    public record BlockState(String why, Duration endsIn, int count) {
    }
}
