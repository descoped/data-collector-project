package io.descoped.dc.api.content;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

/**
 * The limits of a publish, the same shape in every content store: the longest position and the most one write
 * carries. A store reports its limits with {@link ContentStore#limits()} and checks them itself when it publishes,
 * before anything of that write is stored. The numbers, how a store is configured for them and what a position counts
 * toward a write (its framing) belong to the store's backend, so a store for another backend brings its own; this
 * holds what every store does with them, which is splitting a publish into writes ({@link #calls}) and refusing what no
 * write can hold ({@link #requirePublishable}).
 *
 * @param maxPositionBytes the longest position, in UTF-8 bytes
 * @param maxPublishBytes  the most one write carries, in the unit a store counts a position in
 */
public record ContentStoreLimits(int maxPositionBytes, int maxPublishBytes) {

    /**
     * Checks the limits.
     *
     * @param maxPositionBytes the longest position, in UTF-8 bytes
     * @param maxPublishBytes  the most one write carries
     * @throws IllegalArgumentException if either is below 1, or a write carries less than a position may be long
     */
    public ContentStoreLimits {
        if (maxPositionBytes < 1 || maxPublishBytes < maxPositionBytes) {
            throw new IllegalArgumentException("The maximum position length must be at least 1 and the maximum size of"
                    + " a write at least as large: " + maxPositionBytes + ", " + maxPublishBytes);
        }
    }

    /**
     * Splits the positions of a publish into writes, in order, so that no write carries more than
     * {@link #maxPublishBytes()}. A position that no write can hold is a write of its own, which
     * {@link #requirePublishable} then refuses.
     *
     * @param positions what is published, in order
     * @param size      what one of them counts toward a write, as the store counts it
     * @param <T>       what the store holds for a position
     * @return the writes, in order; none if nothing is published
     */
    public <T> List<List<T>> calls(List<T> positions, ToLongFunction<T> size) {
        List<List<T>> calls = new ArrayList<>();
        int start = 0;
        long total = 0;
        for (int i = 0; i < positions.size(); i++) {
            long next = size.applyAsLong(positions.get(i));
            if (i > start && total + next > maxPublishBytes) {
                calls.add(List.copyOf(positions.subList(start, i)));
                start = i;
                total = 0;
            }
            total += next;
        }
        if (start < positions.size()) {
            calls.add(List.copyOf(positions.subList(start, positions.size())));
        }
        return calls;
    }

    /**
     * Checks one position of a write against the limits. A store calls it for every position of a write before it
     * stores any of them.
     *
     * @param position the position
     * @param size     what it counts toward a write, as the store counts it
     * @throws IllegalArgumentException if the position is longer than {@link #maxPositionBytes()}, or its size is more
     *                                  than {@link #maxPublishBytes()}
     */
    public void requirePublishable(String position, long size) {
        long positionBytes = utf8Length(position);
        if (positionBytes > maxPositionBytes) {
            throw new IllegalArgumentException("A position is at most " + maxPositionBytes + " bytes in UTF-8: "
                    + positionBytes);
        }
        if (size > maxPublishBytes) {
            throw new IllegalArgumentException("A position contains at most " + maxPublishBytes + " bytes: " + size);
        }
    }

    // the length in UTF-8, as getBytes(UTF_8).length counts it (an unpaired surrogate is one byte), without encoding
    static long utf8Length(String value) {
        if (value == null) {
            return 0;
        }
        long bytes = 0;
        int length = value.length();
        int i = 0;
        while (i < length) {
            char c = value.charAt(i);
            boolean pair = Character.isHighSurrogate(c) && i + 1 < length && Character.isLowSurrogate(value.charAt(i + 1));
            if (pair) {
                bytes += 4;
            } else if (c < 0x80 || Character.isSurrogate(c)) {
                bytes += 1;
            } else {
                bytes += c < 0x800 ? 2 : 3;
            }
            i += pair ? 2 : 1;
        }
        return bytes;
    }
}
