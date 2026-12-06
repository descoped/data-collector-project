package io.descoped.dc.core.limits;

import java.util.Arrays;

/**
 * How many events came in the last span, counted in buckets of an equal part of it, so its memory is fixed however
 * many events come. The count covers the bucket of now and the ones before it within the span. Not safe for threads.
 */
final class SlidingCount {

    private final long originNanos;
    private final long bucketNanos;
    // the index of the bucket each slot holds, Long.MIN_VALUE for none
    private final long[] indexes;
    private final int[] counts;

    /**
     * A count with no events.
     *
     * @param spanNanos   the span counted
     * @param buckets     the buckets of the span
     * @param originNanos the time the buckets are counted from
     */
    SlidingCount(long spanNanos, int buckets, long originNanos) {
        this.originNanos = originNanos;
        this.bucketNanos = Math.max(1, spanNanos / buckets);
        this.indexes = new long[buckets];
        this.counts = new int[buckets];
        Arrays.fill(indexes, Long.MIN_VALUE);
    }

    /**
     * Counts an event.
     *
     * @param now when it came
     */
    void add(long now) {
        long index = index(now);
        int slot = (int) Math.floorMod(index, (long) indexes.length);
        if (indexes[slot] != index) {
            indexes[slot] = index;
            counts[slot] = 0;
        }
        counts[slot]++;
    }

    /**
     * The events of the span that ends now.
     *
     * @param now the time
     * @return the count
     */
    int count(long now) {
        long index = index(now);
        int sum = 0;
        // the clock does not go back, so no slot holds a bucket after now's
        for (int slot = 0; slot < indexes.length; slot++) {
            if (indexes[slot] > index - indexes.length) {
                sum += counts[slot];
            }
        }
        return sum;
    }

    private long index(long now) {
        return Math.floorDiv(now - originNanos, bucketNanos);
    }
}
