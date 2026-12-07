package io.descoped.dc.core.crawl;

/**
 * The positions a crawl has seen, as a set of 128-bit values in two arrays of longs, open addressing with linear
 * probing: about 32 bytes a position at most, where a set of strings would hold each URL. Not thread-safe.
 */
final class Seen {

    private static final int FIRST_CAPACITY = 64;

    private long[] high = new long[FIRST_CAPACITY];
    private long[] low = new long[FIRST_CAPACITY];
    private boolean[] used = new boolean[FIRST_CAPACITY];
    private int size;

    /**
     * Adds a position.
     *
     * @param bits the high and the low 64 bits of the position
     * @return {@code true} when it was not in the set
     */
    boolean add(long[] bits) {
        if ((size + 1) * 2 > used.length) {
            grow();
        }
        int slot = slot(bits[0], bits[1]);
        if (used[slot]) {
            return false;
        }
        used[slot] = true;
        high[slot] = bits[0];
        low[slot] = bits[1];
        size++;
        return true;
    }

    /**
     * Whether a position is in the set.
     *
     * @param bits the high and the low 64 bits of the position
     * @return {@code true} when it is
     */
    boolean contains(long[] bits) {
        return used[slot(bits[0], bits[1])];
    }

    /**
     * How many positions the set holds.
     *
     * @return the count
     */
    int size() {
        return size;
    }

    // the slot that holds the value, or the empty slot where it goes
    private int slot(long h, long l) {
        int mask = used.length - 1;
        int slot = (int) (h ^ h >>> 32 ^ l) & mask;
        while (used[slot] && (high[slot] != h || low[slot] != l)) {
            slot = slot + 1 & mask;
        }
        return slot;
    }

    private void grow() {
        long[] oldHigh = high;
        long[] oldLow = low;
        boolean[] oldUsed = used;
        high = new long[oldUsed.length * 2];
        low = new long[oldUsed.length * 2];
        used = new boolean[oldUsed.length * 2];
        for (int i = 0; i < oldUsed.length; i++) {
            if (oldUsed[i]) {
                int slot = slot(oldHigh[i], oldLow[i]);
                used[slot] = true;
                high[slot] = oldHigh[i];
                low[slot] = oldLow[i];
            }
        }
    }
}
