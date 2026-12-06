package io.descoped.dc.core.limits;

import java.util.Objects;

/**
 * What a {@link Controller} learned of its host and keeps across runs and restarts, on the controller's clock: the
 * limit and where slow start ended, the ceiling a block left, the baseline, the block in force and when the host last
 * blocked dc. Nothing of a run: no count in flight, no window, no pause.
 *
 * @param limit          the most attempts at once
 * @param ssthresh       where slow start ended, or {@link Integer#MAX_VALUE} when it has not
 * @param ceiling        the ceiling a block left, or {@link Integer#MAX_VALUE} for none
 * @param baselineNanos  the host's own latency, in nanoseconds, or -1 when none was measured
 * @param block          the block in force, or {@code null}
 * @param blocks         the blocks of the host so far
 * @param lastBlockNanos when the host last blocked dc; it counts only when {@code blocked}
 * @param blocked        whether the host ever blocked dc (that dc remembers)
 */
record Learned(int limit, int ssthresh, int ceiling, long baselineNanos, Block block, int blocks,
               long lastBlockNanos, boolean blocked) {

    /**
     * Whether a later state differs in what is worth writing: the limit, where slow start ended, the ceiling, the
     * baseline or a block.
     *
     * @param other the other state, or {@code null}
     * @return {@code true} when it differs
     */
    boolean differsFrom(Learned other) {
        return other == null || limit != other.limit || ssthresh != other.ssthresh || ceiling != other.ceiling
                || baselineNanos != other.baselineNanos || blocks != other.blocks
                || !Objects.equals(block, other.block);
    }
}
