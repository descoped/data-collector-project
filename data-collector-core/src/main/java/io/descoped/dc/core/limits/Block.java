package io.descoped.dc.core.limits;

/**
 * A block of a host: it stopped answering dc with content. While it is in force no attempt starts and none is
 * retried.
 *
 * @param count      the how many-th block of the host, from 1
 * @param untilNanos when its cool-down ends: the host is probed again with one attempt at once from then; a store of
 *                   host state keeps it to this time
 * @param why        what the block was told by: {@link Outcome#BLOCKED} or {@link Outcome#REFUSED}
 */
public record Block(int count, long untilNanos, Outcome why) {

    /**
     * Whether the block is in force.
     *
     * @param now the time
     * @return {@code true} when its cool-down has not ended
     */
    public boolean inForce(long now) {
        return now - untilNanos < 0;
    }
}
