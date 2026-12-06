package io.descoped.dc.core.limits;

/**
 * The class of a window's latency against the host's baseline: the 90th percentile of the window's answers to the
 * first byte, compared with the lowest median of the last minutes ({@link Defaults.Cuts#holdOver()},
 * {@link Defaults.Cuts#cutOver()}); a percentile at most {@link Defaults.Cuts#noise()} over the baseline is normal,
 * whatever its ratio.
 */
public enum Latency {

    /**
     * At most {@code holdOver} times the baseline: the window may be clean.
     */
    NORMAL,

    /**
     * Over {@code holdOver} times the baseline: the limit holds, it does not grow.
     */
    HOLD,

    /**
     * Over {@code cutOver} times the baseline: the limit is cut by {@link Defaults.Cuts#slow()}.
     */
    CUT;

    /**
     * The class of a window's 90th percentile.
     *
     * @param p90      the 90th percentile of the window, in nanoseconds
     * @param baseline the baseline, in nanoseconds
     * @param cuts     the thresholds
     * @return the class
     */
    static Latency of(long p90, long baseline, Defaults.Cuts cuts) {
        if (p90 - baseline <= cuts.noise().toNanos()) {
            return NORMAL;
        }
        if (p90 > baseline * cuts.cutOver()) {
            return CUT;
        }
        if (p90 > baseline * cuts.holdOver()) {
            return HOLD;
        }
        return NORMAL;
    }
}
