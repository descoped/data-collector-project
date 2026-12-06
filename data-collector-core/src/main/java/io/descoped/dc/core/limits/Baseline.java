package io.descoped.dc.core.limits;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The lowest median latency of the windows that ended in the last span: a sliding minimum, which keeps only the
 * medians that can still become the lowest (each later one is higher), so its memory stays small. Not safe for
 * threads.
 */
final class Baseline {

    private record Entry(long atNanos, long medianNanos) {
    }

    private final long spanNanos;
    private final Deque<Entry> entries = new ArrayDeque<>();

    /**
     * A baseline with no median yet.
     *
     * @param spanNanos how long a median counts
     */
    Baseline(long spanNanos) {
        this.spanNanos = spanNanos;
    }

    /**
     * Adds the median of a window that ended.
     *
     * @param now         when it ended
     * @param medianNanos its median
     */
    void add(long now, long medianNanos) {
        while (!entries.isEmpty() && entries.peekLast().medianNanos() >= medianNanos) {
            entries.pollLast();
        }
        entries.addLast(new Entry(now, medianNanos));
    }

    /**
     * The baseline at a time: the medians older than the span are dropped first.
     *
     * @param now the time
     * @return the lowest median, in nanoseconds, or -1 when there is none
     */
    long at(long now) {
        while (!entries.isEmpty() && now - entries.peekFirst().atNanos() >= spanNanos) {
            entries.pollFirst();
        }
        return last();
    }

    /**
     * The baseline as last measured, nothing dropped.
     *
     * @return the lowest median, in nanoseconds, or -1 when there is none
     */
    long last() {
        return entries.isEmpty() ? -1 : entries.peekFirst().medianNanos();
    }

    /**
     * Forgets every median, so the next window's is the baseline.
     */
    void clear() {
        entries.clear();
    }
}
