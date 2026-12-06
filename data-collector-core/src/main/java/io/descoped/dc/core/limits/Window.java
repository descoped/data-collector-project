package io.descoped.dc.core.limits;

import java.util.Arrays;

/**
 * The answers of one window: those of attempts sent since the last cut, from its start until it has {@code size}
 * answers or has lasted its longest. Not safe for threads.
 */
final class Window {

    private final long startNanos;
    private final int size;
    // the latencies of the OK answers, in nanoseconds
    private final long[] latencies;
    private int oks;
    private int answers;
    private int inUse;
    private boolean bad;
    private int refusals;

    /**
     * A window that starts.
     *
     * @param startNanos when it starts
     * @param size       the answers it ends after
     */
    Window(long startNanos, int size) {
        this.startNanos = startNanos;
        this.size = size;
        this.latencies = new long[size];
    }

    /**
     * Counts an answer that was {@link Outcome#OK}.
     *
     * @param latencyNanos its latency
     * @param inFlight     the attempts in flight when it was sent
     */
    void ok(long latencyNanos, int inFlight) {
        latencies[oks++] = latencyNanos;
        answer(inFlight);
    }

    /**
     * Counts an answer that makes the window not clean, but does not cut.
     *
     * @param inFlight the attempts in flight when it was sent
     */
    void bad(int inFlight) {
        bad = true;
        answer(inFlight);
    }

    /**
     * Counts a refusal toward a block.
     *
     * @return the refusals of the window, this one included
     */
    // takes over the bad signal and the refusals of a window this one replaces before its end
    void carry(Window replaced) {
        bad |= replaced.bad;
        refusals += replaced.refusals;
    }

    int refusal() {
        return ++refusals;
    }

    private void answer(int inFlight) {
        answers++;
        inUse = Math.max(inUse, inFlight);
    }

    long startNanos() {
        return startNanos;
    }

    int answers() {
        return answers;
    }

    int size() {
        return size;
    }

    boolean full() {
        return answers >= size;
    }

    boolean bad() {
        return bad;
    }

    /**
     * The most attempts that were in flight at once in the window.
     *
     * @return the most, 0 when it had no answer
     */
    int inUse() {
        return inUse;
    }

    boolean hasLatencies() {
        return oks > 0;
    }

    /**
     * A percentile of the latencies of the OK answers, by the nearest rank.
     *
     * @param share the percentile, as a share in (0, 1]
     * @return the latency, in nanoseconds; the window has one or more
     */
    long percentile(double share) {
        return percentile(latencies, oks, share);
    }

    /**
     * A percentile of the first values of an array, by the nearest rank.
     *
     * @param values the values
     * @param count  how many of them count, one or more
     * @param share  the percentile, as a share in (0, 1]
     * @return the value
     */
    static long percentile(long[] values, int count, double share) {
        long[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        return sorted[(int) Math.ceil(share * count) - 1];
    }
}
