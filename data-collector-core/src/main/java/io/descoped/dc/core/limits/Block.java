package io.descoped.dc.core.limits;

/**
 * A block of a host: it stopped answering dc with content. While it is in force no attempt starts and none is
 * retried.
 *
 * @param count      the how many-th block of the host in the run, from 1
 * @param untilNanos when its cool-down ends: the host is probed again with one attempt at once from then, unless the
 *                   block is the last; a store of host state keeps it to this time
 * @param why        what the block was told by: {@link Outcome#BLOCKED} or {@link Outcome#REFUSED}
 * @param last       whether the block ends the run's work on the host: it never lifts in the run
 */
public record Block(int count, long untilNanos, Outcome why, boolean last) {

    /**
     * Whether the block is in force.
     *
     * @param now the time
     * @return {@code true} when it is the last, or its cool-down has not ended
     */
    public boolean inForce(long now) {
        return last || now - untilNanos < 0;
    }
}
