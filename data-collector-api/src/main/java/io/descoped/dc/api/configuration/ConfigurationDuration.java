package io.descoped.dc.api.configuration;

import java.time.Duration;
import java.time.format.DateTimeParseException;

/**
 * The one reading of a duration in dc's configuration: an ISO-8601 duration, such as {@code PT30S} or {@code P7D},
 * read with {@link Duration#parse}, the spaces around it taken away. A key that holds a duration names no unit. A value
 * that is not a duration fails with a message that names the key and never the value, which may be secret.
 */
public final class ConfigurationDuration {

    private ConfigurationDuration() {
    }

    /**
     * Reads a duration of zero or more.
     *
     * @param key       the key, which a failure names
     * @param value     the value, or {@code null} or blank when the key is not set
     * @param otherwise the duration when the key is not set
     * @return the duration
     * @throws IllegalArgumentException when the value is not an ISO-8601 duration, or is below zero
     */
    public static Duration read(String key, String value, Duration otherwise) {
        if (value == null || value.isBlank()) {
            return otherwise;
        }
        Duration duration;
        try {
            duration = Duration.parse(value.strip());
        } catch (DateTimeParseException _) {
            throw new IllegalArgumentException(key + " is not an ISO-8601 duration, such as PT30S");
        }
        if (duration.isNegative()) {
            throw new IllegalArgumentException(key + " is below zero");
        }
        return duration;
    }

    /**
     * Reads a duration above zero.
     *
     * @param key       the key, which a failure names
     * @param value     the value, or {@code null} or blank when the key is not set
     * @param otherwise the duration when the key is not set
     * @return the duration
     * @throws IllegalArgumentException when the value is not an ISO-8601 duration, or is not above zero
     */
    public static Duration positive(String key, String value, Duration otherwise) {
        Duration duration = read(key, value, otherwise);
        if (duration.isZero()) {
            throw new IllegalArgumentException(key + " is not above zero");
        }
        return duration;
    }
}
