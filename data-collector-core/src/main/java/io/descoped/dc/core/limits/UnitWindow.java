package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.Arrays;

/**
 * The units spent in the window of one budget, on the wall clock in milliseconds since the epoch: rolling (the units
 * of the last window's length) or fixed (the units of the window that started at the last multiple of its length
 * from the epoch, which is midnight UTC; a length that divides a day starts at each midnight).
 * <p>
 * A rolling window counts its units in {@value #BUCKETS} buckets of a sixtieth of its length (rounded up to a whole
 * millisecond), and a unit counts from its bucket's start until a window after its bucket's end: so the units that
 * count at any time hold every unit spent in the window's length before it, and dc never spends more than the budget
 * in any span of that length, whether the source counts its window rolling or fixed. A fixed window has one bucket,
 * its own. Pure: no clock, no thread, no I/O; the time is given on every call.
 */
final class UnitWindow {

    /**
     * The buckets of a rolling window.
     */
    static final int BUCKETS = 60;

    private static final long NONE = Long.MIN_VALUE;

    private final Duration length;
    private final boolean fixed;
    private final long bucketMillis;
    // the buckets that count at one time: 61 of a rolling window, 1 of a fixed one
    private final int span;
    // by slot (the bucket's index modulo the span): the units of the bucket, and the bucket's index, or NONE
    private final long[] units;
    private final long[] index;

    /**
     * An empty window.
     *
     * @param length the window's length, at least a millisecond
     * @param fixed  whether its windows are fixed from the epoch, else rolling
     */
    UnitWindow(Duration length, boolean fixed) {
        long millis = length.toMillis();
        if (millis < 1) {
            throw new IllegalArgumentException("A window is a millisecond or longer: " + length);
        }
        this.length = length;
        this.fixed = fixed;
        this.bucketMillis = fixed ? millis : Math.ceilDiv(millis, BUCKETS);
        this.span = fixed ? 1 : BUCKETS + 1;
        this.units = new long[span];
        this.index = new long[span];
        Arrays.fill(index, NONE);
    }

    Duration length() {
        return length;
    }

    boolean fixed() {
        return fixed;
    }

    /**
     * The units that count at a time.
     *
     * @param now the time, in milliseconds since the epoch
     * @return the units
     */
    long spent(long now) {
        long current = bucket(now);
        long sum = 0;
        for (int slot = 0; slot < span; slot++) {
            if (counts(index[slot], current)) {
                sum += units[slot];
            }
        }
        return sum;
    }

    /**
     * Adds units spent at a time to its bucket; units given back (below zero) take from it, never below none. Units of
     * a bucket that no longer counts at the time of the latest bucket held are left out: they count nowhere.
     *
     * @param at    when they were spent, in milliseconds since the epoch
     * @param count the units, or below zero for units given back
     */
    void add(long at, long count) {
        if (count == 0) {
            return;
        }
        long bucket = bucket(at);
        int slot = Math.floorMod(bucket, span);
        if (index[slot] == bucket) {
            units[slot] = Math.max(0, units[slot] + count);
        } else if (index[slot] == NONE || index[slot] < bucket) {
            index[slot] = bucket;
            units[slot] = Math.max(0, count);
        }
        // else: a later bucket holds the slot, and this one no longer counts
    }

    /**
     * The earliest time at which units that count now have stopped counting so that at least so many fewer count
     * (no unit spent after now counted).
     *
     * @param now    the time, in milliseconds since the epoch
     * @param needed the units to be freed, above zero
     * @return the time, or {@link Long#MAX_VALUE} when fewer than that count now
     */
    long freedAt(long now, long needed) {
        long current = bucket(now);
        long freed = 0;
        for (long bucket = current - span + 1; bucket <= current; bucket++) {
            int slot = Math.floorMod(bucket, span);
            if (index[slot] == bucket) {
                freed += units[slot];
            }
            if (freed >= needed) {
                // a unit of the bucket counts until the bucket span buckets on starts
                return Math.multiplyExact(bucket + span, bucketMillis);
            }
        }
        return Long.MAX_VALUE;
    }

    /**
     * When the window that counts now ends: for a fixed window the start of the next, for a rolling one a window's
     * length from now.
     *
     * @param now the time, in milliseconds since the epoch
     * @return the time
     */
    long endOf(long now) {
        return fixed ? Math.multiplyExact(bucket(now) + 1, bucketMillis) : now + length.toMillis();
    }

    /**
     * Forgets every unit: the window renewed.
     */
    void clear() {
        Arrays.fill(units, 0);
        Arrays.fill(index, NONE);
    }

    /**
     * The buckets that count at a time, as a store keeps them: the index of the first and the units of each, from
     * the oldest.
     *
     * @param now the time, in milliseconds since the epoch
     * @return the buckets
     */
    Buckets buckets(long now) {
        long current = bucket(now);
        long first = current - span + 1;
        long[] counted = new long[span];
        for (long bucket = first; bucket <= current; bucket++) {
            int slot = Math.floorMod(bucket, span);
            counted[(int) (bucket - first)] = index[slot] == bucket ? units[slot] : 0;
        }
        return new Buckets(first, bucketMillis, counted);
    }

    /**
     * Takes back the buckets a store kept; those that no longer count are left out.
     *
     * @param kept the buckets
     */
    void restore(Buckets kept) {
        if (kept.millis() != bucketMillis) {
            // kept for another window: nothing of it fits this one
            return;
        }
        long[] keptUnits = kept.units();
        for (int i = 0; i < keptUnits.length; i++) {
            add(Math.multiplyExact(kept.first() + i, bucketMillis), keptUnits[i]);
        }
    }

    private long bucket(long at) {
        return Math.floorDiv(at, bucketMillis);
    }

    private boolean counts(long bucket, long current) {
        return bucket != NONE && bucket <= current && bucket > current - span;
    }

    /**
     * The buckets of a window as a store keeps them: a value of the moment it is taken, never compared (it holds an
     * array).
     */
    static final class Buckets {
        private final long first;
        private final long millis;
        private final long[] units;

        /**
         * Buckets.
         *
         * @param first  the index of the first bucket (its start divided by its length)
         * @param millis the length of a bucket, in milliseconds
         * @param units  the units of each bucket, from the first
         */
        Buckets(long first, long millis, long[] units) {
            this.first = first;
            this.millis = millis;
            this.units = units.clone();
        }

        long first() {
            return first;
        }

        long millis() {
            return millis;
        }

        long[] units() {
            return units.clone();
        }
    }
}
