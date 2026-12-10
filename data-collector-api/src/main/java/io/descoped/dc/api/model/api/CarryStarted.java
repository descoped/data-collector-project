package io.descoped.dc.api.model.api;

import java.time.Duration;

/**
 * A carried time, written {@code carry name = started minus d as "pattern" in "zone"}: the time the pass started,
 * from the worker's clock and kept across the runs of the pass, less an overlap, as text in a pattern and a zone. The
 * pattern has a fixed width, so the values compare as text. A pass from a carried time with an overlap skips the
 * positions the pass before it listed.
 *
 * @param minus   the overlap taken off the time, more than zero, or {@code null} for none
 * @param pattern the pattern of the text, as {@link java.time.format.DateTimeFormatter#ofPattern(String)} reads it,
 *                or {@code null} for {@link #DEFAULT_PATTERN}
 * @param zone    the zone of the text, as {@link java.time.ZoneId#of(String)} reads it, or {@code null} for
 *                {@link #DEFAULT_ZONE}
 */
public record CarryStarted(Duration minus, String pattern, String zone) implements CarryValue {

    /**
     * The pattern of a carried time that names none: ISO-8601 to the second, with its offset, of one width in every
     * zone ({@code 2026-12-10T07:50:00+00:00}).
     */
    public static final String DEFAULT_PATTERN = "uuuu-MM-dd'T'HH:mm:ssxxx";

    /**
     * The zone of a carried time that names none.
     */
    public static final String DEFAULT_ZONE = "UTC";

    /**
     * Creates the carried time.
     *
     * @param minus   the overlap, or {@code null} for none
     * @param pattern the pattern, or {@code null} for the default
     * @param zone    the zone, or {@code null} for the default
     * @throws IllegalArgumentException if the overlap is not longer than zero
     */
    public CarryStarted {
        if (minus != null && (minus.isNegative() || minus.isZero())) {
            throw new IllegalArgumentException("minus is not longer than zero: " + minus);
        }
    }

    /**
     * The pattern of the text: its own, or {@link #DEFAULT_PATTERN}.
     *
     * @return the pattern
     */
    public String patternOrDefault() {
        return pattern == null ? DEFAULT_PATTERN : pattern;
    }

    /**
     * The zone of the text: its own, or {@link #DEFAULT_ZONE}.
     *
     * @return the zone
     */
    public String zoneOrDefault() {
        return zone == null ? DEFAULT_ZONE : zone;
    }
}
