package io.descoped.dc.core.limits;

import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.UnitBudget;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The numbers a budget's lines read from the headers of an answer ({@code left from}, {@code renews from}, a cost's
 * {@code or header}): a whole number that is the header's whole value, or the parameter of an item of the header read
 * as a structured list (RFC 9651, 3.1), as in {@code RateLimit: "default";r=50;t=30}. A header that is missing, or a
 * value that is not a whole number of 0 or more, gives nothing; a decimal gives its whole part. Nothing here logs or
 * throws with a value.
 */
public final class BudgetHeaders {

    private BudgetHeaders() {
    }

    /**
     * The whole number a header read gives.
     *
     * @param headers the headers of an answer
     * @param read    what to read
     * @return the number, or {@code null} when there is none
     */
    public static Long number(Map<String, List<String>> headers, HeaderRead read) {
        String value = first(headers, read.header());
        if (value == null) {
            return null;
        }
        if (read.item() == null) {
            return whole(value);
        }
        for (String member : members(value)) {
            List<String> parts = parts(member);
            if (!parts.isEmpty() && read.item().equals(unquoted(parts.getFirst()))) {
                return parameter(parts.subList(1, parts.size()), read.key());
            }
        }
        return null;
    }

    // the number a parameter of a member gives, by its key; null when it is not there or has no value
    private static Long parameter(List<String> parameters, String key) {
        for (String parameter : parameters) {
            int equals = parameter.indexOf('=');
            if ((equals < 0 ? parameter : parameter.substring(0, equals)).strip().equals(key)) {
                return equals < 0 ? null : whole(parameter.substring(equals + 1));
            }
        }
        return null;
    }

    /**
     * When the budget renews, as the header its {@code renews from} line reads says: in so many seconds from now, at
     * so many seconds since the epoch, or at a date (ISO 8601 with an offset, or an HTTP date).
     *
     * @param headers the headers of an answer
     * @param renews  the line
     * @param now     the time the answer is in
     * @return the time, or {@code null} when the header says none
     */
    public static Instant renews(Map<String, List<String>> headers, UnitBudget.Renews renews, Instant now) {
        if (renews.form() == UnitBudget.Renews.Form.DATE && renews.from().item() == null) {
            String value = first(headers, renews.from().header());
            return value == null ? null : date(value.strip());
        }
        Long number = number(headers, renews.from());
        if (number == null) {
            return null;
        }
        return switch (renews.form()) {
            case SECONDS -> number > Integer.MAX_VALUE ? null : now.plusSeconds(number);
            case EPOCH_SECONDS -> number > Instant.MAX.getEpochSecond() ? null : Instant.ofEpochSecond(number);
            // a date in a parameter is no number
            case DATE -> null;
        };
    }

    // the first value of a header, whatever the case of its name
    private static String first(Map<String, List<String>> headers, String name) {
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            if (name.equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
                return header.getValue().getFirst();
            }
        }
        return null;
    }

    // a whole number of 0 or more, or the whole part of a decimal; null for anything else
    private static Long whole(String value) {
        String text = value.strip();
        int dot = text.indexOf('.');
        String digits = dot < 0 ? text : text.substring(0, dot);
        if (digits.isEmpty() || digits.length() > 18 || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        if (dot >= 0 && !text.substring(dot + 1).chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        return Long.parseLong(digits);
    }

    private static Instant date(String text) {
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException _) {
            // an HTTP date, then
        }
        try {
            return ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeParseException _) {
            return null;
        }
    }

    // the members of a structured list: split at the commas outside a string
    private static List<String> members(String value) {
        return split(value, ',');
    }

    // an item and its parameters: split at the semicolons outside a string
    private static List<String> parts(String member) {
        List<String> parts = new ArrayList<>();
        for (String part : split(member, ';')) {
            parts.add(part.strip());
        }
        return parts;
    }

    private static List<String> split(String value, char at) {
        List<String> parts = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' && (i == 0 || value.charAt(i - 1) != '\\')) {
                quoted = !quoted;
            }
            if (c == at && !quoted) {
                parts.add(part.toString().strip());
                part.setLength(0);
            } else {
                part.append(c);
            }
        }
        parts.add(part.toString().strip());
        return parts;
    }

    // a token, or the text of a string without its quotes
    private static String unquoted(String item) {
        if (item.length() >= 2 && item.startsWith("\"") && item.endsWith("\"")) {
            return item.substring(1, item.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return item;
    }
}
