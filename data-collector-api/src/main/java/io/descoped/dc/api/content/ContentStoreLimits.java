package io.descoped.dc.api.content;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToLongFunction;

/**
 * The limits of a publish, the same in every content store: the longest position and the most one write carries.
 * A store reports its limits with {@link ContentStore#limits()} and checks them itself when it publishes, before
 * anything of that write is stored. The keys, the defaults and the way a size is counted are those of rawdata-client,
 * so one configuration means one thing in every store.
 * <ul>
 *     <li>{@value #MAX_POSITION_BYTES}: the longest position, in UTF-8 bytes (default
 *     {@value #DEFAULT_MAX_POSITION_BYTES}).</li>
 *     <li>{@value #MAX_PUBLISH_BYTES}: the most one write carries, in bytes (default
 *     {@value #DEFAULT_MAX_PUBLISH_BYTES}, 256 MiB). A publish of many positions goes in as many writes as it needs,
 *     in order ({@link #calls}); one position that no write can hold is refused.</li>
 * </ul>
 *
 * @param maxPositionBytes the longest position, in UTF-8 bytes
 * @param maxPublishBytes  the most one write carries, in bytes
 */
public record ContentStoreLimits(int maxPositionBytes, int maxPublishBytes) {

    /**
     * The configuration key of the longest position.
     */
    public static final String MAX_POSITION_BYTES = "rawdata.limits.max-position-bytes";

    /**
     * The configuration key of the most one write carries.
     */
    public static final String MAX_PUBLISH_BYTES = "rawdata.limits.max-publish-bytes";

    /**
     * The longest position by default, in UTF-8 bytes.
     */
    public static final int DEFAULT_MAX_POSITION_BYTES = 2000;

    /**
     * The most one write carries by default: 256 MiB.
     */
    public static final int DEFAULT_MAX_PUBLISH_BYTES = 256 * 1024 * 1024;

    /**
     * The highest publish limit that can be configured: 512 MiB.
     */
    public static final int MAX_PUBLISH_BYTES_CEILING = 512 * 1024 * 1024;

    /**
     * What a position counts beyond its own bytes and its content: its id, its sequence number and the framing a
     * store adds.
     */
    public static final int MESSAGE_OVERHEAD_BYTES = 32;

    /**
     * What each content key counts beyond its name and its content: the framing a store adds.
     */
    public static final int CONTENT_OVERHEAD_BYTES = 10;

    /**
     * The limits when none are configured.
     */
    public static final ContentStoreLimits DEFAULT = new ContentStoreLimits(DEFAULT_MAX_POSITION_BYTES, DEFAULT_MAX_PUBLISH_BYTES);

    /**
     * Checks the limits.
     *
     * @param maxPositionBytes the longest position, in UTF-8 bytes
     * @param maxPublishBytes  the most one write carries, in bytes
     * @throws IllegalArgumentException if the position limit is below 1, the publish limit cannot hold the longest
     *                                  position ({@value #MESSAGE_OVERHEAD_BYTES} bytes more), or the publish limit is
     *                                  above {@value #MAX_PUBLISH_BYTES_CEILING}
     */
    public ContentStoreLimits {
        if (maxPublishBytes > MAX_PUBLISH_BYTES_CEILING) {
            throw new IllegalArgumentException("Configuration '" + MAX_PUBLISH_BYTES + "' must be at most "
                    + MAX_PUBLISH_BYTES_CEILING + ": " + maxPublishBytes);
        }
        if (maxPositionBytes < 1 || (long) maxPositionBytes + MESSAGE_OVERHEAD_BYTES > maxPublishBytes) {
            throw new IllegalArgumentException("Configuration '" + MAX_POSITION_BYTES + "' must be at least 1, and '"
                    + MAX_PUBLISH_BYTES + "' (" + maxPublishBytes + ") must hold the longest position, "
                    + MESSAGE_OVERHEAD_BYTES + " bytes more: " + maxPositionBytes);
        }
    }

    /**
     * Reads the limits from a store's configuration; a missing key gives its default.
     *
     * @param configuration the configuration
     * @return the limits
     * @throws NullPointerException     if the configuration is null
     * @throws IllegalArgumentException if a value is not a whole number or out of range; the message names the key
     */
    public static ContentStoreLimits of(Map<String, String> configuration) {
        Objects.requireNonNull(configuration, "configuration");
        return new ContentStoreLimits(number(configuration, MAX_POSITION_BYTES, DEFAULT_MAX_POSITION_BYTES),
                number(configuration, MAX_PUBLISH_BYTES, DEFAULT_MAX_PUBLISH_BYTES));
    }

    private static int number(Map<String, String> configuration, String key, int defaultValue) {
        String value = configuration.get(key);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Configuration '" + key + "' must be a whole number: '" + value + "'", e);
        }
    }

    /**
     * What a position counts toward {@link #maxPublishBytes()}: the UTF-8 bytes of the position and of its content
     * keys, the stored length of each content, {@value #MESSAGE_OVERHEAD_BYTES} bytes for the position and
     * {@value #CONTENT_OVERHEAD_BYTES} bytes for each content key. The manifest is one of the contents. The stored
     * length is what the store writes: with encryption on it is more than the content's own length.
     *
     * @param position       the position
     * @param storedLengths the stored length of each content, by content key
     * @return the size, in bytes
     * @throws NullPointerException if the lengths are null
     */
    public static long size(String position, Map<String, Integer> storedLengths) {
        long size = MESSAGE_OVERHEAD_BYTES + utf8Length(position);
        for (Map.Entry<String, Integer> content : storedLengths.entrySet()) {
            size += CONTENT_OVERHEAD_BYTES + utf8Length(content.getKey()) + content.getValue();
        }
        return size;
    }

    /**
     * Splits the positions of a publish into writes, in order, so that no write carries more than
     * {@link #maxPublishBytes()}. A position that no write can hold is a write of its own, which
     * {@link #requirePublishable} then refuses.
     *
     * @param positions what is published, in order
     * @param size      the {@link #size size} of one of them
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
     * @param size     its {@link #size size}
     * @throws IllegalArgumentException if the position is longer than {@link #maxPositionBytes()}, or its size is more
     *                                  than {@link #maxPublishBytes()}
     */
    public void requirePublishable(String position, long size) {
        long positionBytes = utf8Length(position);
        if (positionBytes > maxPositionBytes) {
            throw new IllegalArgumentException("A position is at most " + maxPositionBytes + " bytes in UTF-8 ('"
                    + MAX_POSITION_BYTES + "'): " + positionBytes);
        }
        if (size > maxPublishBytes) {
            throw new IllegalArgumentException("A position carries at most " + maxPublishBytes + " bytes ('"
                    + MAX_PUBLISH_BYTES + "'): " + size);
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
