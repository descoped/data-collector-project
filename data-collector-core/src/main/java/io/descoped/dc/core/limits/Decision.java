package io.descoped.dc.core.limits;

import java.time.Duration;

/**
 * What the controller decided, clamped to the host's caps: what the gate applies to every start from now on.
 *
 * @param limit           the most attempts in flight at once, at least 1; a lower limit than before takes effect for
 *                        new places, places held are not taken back
 * @param spacing         the time between two starts, its jitter drawn; never under the caps' spacing
 * @param pauseUntilNanos no attempt starts before this time; the time of the decision when the host is not paused
 * @param block           the block in force, or {@code null} when there is none
 * @param generation      the generation of the last cut, which every attempt started from now on carries in its
 *                        {@link Sample}
 */
public record Decision(int limit, Duration spacing, long pauseUntilNanos, Block block, long generation) {

    /**
     * Whether an attempt may start at a time, as far as the pause and the block go (the limit and the spacing are the
     * gate's to count).
     *
     * @param now the time
     * @return {@code true} when no block is in force and the pause has ended
     */
    public boolean mayStart(long now) {
        return (block == null || !block.inForce(now)) && now - pauseUntilNanos >= 0;
    }
}
