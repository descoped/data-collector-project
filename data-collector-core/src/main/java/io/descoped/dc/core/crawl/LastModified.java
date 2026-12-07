package io.descoped.dc.core.crawl;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code lastmod} of a sitemap's entry, in the W3C Datetime form: a year, a month or a date, or a date with a time
 * and its zone.
 *
 * @param text    as the sitemap writes it
 * @param instant the first instant it can mean: a date without a time is read in UTC
 */
public record LastModified(String text, Instant instant) {

    private static final Pattern W3C = Pattern.compile("(?<year>\\d{4})(?:-(?<month>\\d{2})(?:-(?<day>\\d{2})"
            + "(?:T(?<hour>\\d{2}):(?<minute>\\d{2})(?::(?<second>\\d{2})(?:\\.(?<fraction>\\d++))?+)?+"
            + "(?<zone>Z|[+-]\\d{2}:\\d{2}))?+)?+)?+");

    /**
     * The value a text writes.
     *
     * @param text the text, without surrounding space
     * @return the value, or {@code null} when the text is not a W3C date or date-time
     */
    static LastModified parse(String text) {
        Matcher matcher = W3C.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.of(number(matcher, "year", 0), number(matcher, "month", 1),
                    number(matcher, "day", 1));
            if (matcher.group("zone") == null) {
                return new LastModified(text, date.atStartOfDay().toInstant(ZoneOffset.UTC));
            }
            String fraction = matcher.group("fraction");
            int nanos = fraction == null ? 0 : Integer.parseInt((fraction + "00000000").substring(0, 9));
            LocalTime time = LocalTime.of(number(matcher, "hour", 0), number(matcher, "minute", 0),
                    number(matcher, "second", 0), nanos);
            return new LastModified(text,
                    OffsetDateTime.of(date, time, ZoneOffset.of(matcher.group("zone"))).toInstant());
        } catch (DateTimeException _) {
            return null;
        }
    }

    private static int number(Matcher matcher, String group, int absent) {
        String digits = matcher.group(group);
        return digits == null ? absent : Integer.parseInt(digits);
    }
}
