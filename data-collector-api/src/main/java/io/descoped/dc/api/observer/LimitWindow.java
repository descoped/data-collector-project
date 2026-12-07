package io.descoped.dc.api.observer;

import java.time.Duration;

/**
 * A window of the host limiter that ended: the answers it judged and what it decided from them. A window is the
 * answers to the attempts sent since the last cut, from its start until it has as many answers as the limit (within
 * dc's bounds) or has lasted its longest; a window that a cut or a block ends early is not told as one (the cut is
 * told as a change of the limit). Numbers only: no URL, header or body.
 *
 * @param limit     the most attempts at once to the host in the window
 * @param next      the most attempts at once from its end: higher after a clean window whose limit was used, lower
 *                  after a cut for slowness, else the same
 * @param answers   the answers the window counted
 * @param inUse     the most attempts that were in flight at once in it
 * @param p50       the median latency to the first byte of its OK answers, or {@code null} when it had none
 * @param p90       the 90th percentile of those latencies, or {@code null} when it had none
 * @param baseline  the host's baseline the window was judged against (the lowest median of the last minutes), or
 *                  {@code null} when there was none yet
 * @param latency   how the window's p90 compared with the baseline
 * @param measuring whether the baseline was measured again in it, or it was the climb back after that measure: such a
 *                  window does not grow the limit
 * @param lasted    how long the window lasted
 * @param spacing   the time between two starts to the host that the limiter decided when the window ended
 */
public record LimitWindow(int limit, int next, int answers, int inUse, Duration p50, Duration p90, Duration baseline,
                          Latency latency, boolean measuring, Duration lasted, Duration spacing) {

    /**
     * How a window's 90th percentile latency compared with the host's baseline.
     */
    public enum Latency {

        /**
         * At most 1.5 times the baseline, or within the noise of the machine: the window may be clean.
         */
        NORMAL,

        /**
         * Over 1.5 times the baseline: the limit holds, it does not grow.
         */
        HOLD,

        /**
         * Over 2 times the baseline: the limit is cut.
         */
        CUT
    }
}
