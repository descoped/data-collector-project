package io.descoped.dc.core.limits;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * The wait a {@code Retry-After} header of an answer asks for (RFC 9110, 10.2.3): a whole number of seconds, or an
 * HTTP date, from which the wait is counted from now; a date that has passed asks for no wait. A value that is
 * neither asks for nothing, as an answer without the header does. The limiter reads it to pause a host
 * ({@link Outcome#BUSY_TOLD}).
 */
public final class RetryAfter {

    private static final String NAME = "Retry-After";

    private RetryAfter() {
    }

    /**
     * The wait the {@code Retry-After} of headers asks for, its first value, whatever the case of its name.
     *
     * @param headers the headers of an answer
     * @param now     the time the wait is counted from
     * @return the wait, or {@code null} when the headers have no {@code Retry-After} that is seconds or a date
     */
    public static Duration of(Map<String, List<String>> headers, Instant now) {
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            if (NAME.equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
                return parse(header.getValue().getFirst(), now);
            }
        }
        return null;
    }

    /**
     * The wait a value of {@code Retry-After} asks for.
     *
     * @param value the value
     * @param now   the time the wait is counted from
     * @return the wait, or {@code null} when the value is not seconds or a date
     */
    public static Duration parse(String value, Instant now) {
        String text = value.strip();
        if (!text.isEmpty() && text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            try {
                return Duration.ofSeconds(Long.parseLong(text));
            } catch (NumberFormatException _) {
                // more seconds than a long holds: longer than any bound
                return Duration.ofSeconds(Long.MAX_VALUE);
            }
        }
        try {
            Instant at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return at.isAfter(now) ? Duration.between(now, at) : Duration.ZERO;
        } catch (DateTimeParseException _) {
            return null;
        }
    }
}
