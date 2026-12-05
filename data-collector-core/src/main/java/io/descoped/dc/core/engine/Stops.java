package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Comparison;
import io.descoped.dc.api.model.Feed;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The {@code stop when} of a feed: two values of a page compared, by one rule whatever query gave them.
 * <ul>
 *   <li>A number is a number of any type ({@code 2} and {@code 2.0} are equal), and a text that reads as one: an
 *       optional minus, digits, and an optional decimal part after a point ({@code "10"}, {@code "-2.5"}), with spaces
 *       around it left out. XPath, regex and CSS give text, and their {@code "10"} is the number 10.</li>
 *   <li>{@code <}, {@code <=}, {@code >} and {@code >=} compare numbers only: a value that is not a number fails the
 *       page, with a message that names the feed and the side, never the value.</li>
 *   <li>{@code =} and {@code !=} compare two numbers as numbers ({@code "2"} equals {@code 2}), and any other two
 *       values as they are: a text equals the same text, a boolean the same boolean, {@code null} only {@code null}.</li>
 * </ul>
 */
final class Stops {

    // a whole or decimal number, as a text of a query writes it
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");

    private Stops() {
    }

    /**
     * Whether the stop of a feed holds on a page.
     *
     * @param feed      the feed, whose stop is asked
     * @param queries   the queries of the run
     * @param document  the page's document
     * @param body      the page's response body
     * @param variables the page's variables
     * @return whether it holds
     * @throws ExecutionException when the stop orders a value that is not a number
     */
    static boolean holds(Feed feed, QueryRunner queries, Doc document, byte[] body, Map<String, Object> variables) {
        Object left = queries.value(feed.stop().left(), document, body, variables);
        Object right = queries.value(feed.stop().right(), document, body, variables);
        return compare(feed.id(), left, feed.stop().comparison(), right);
    }

    /**
     * Compares two values.
     *
     * @param feed       the id of the feed, for the message of a failure
     * @param left       the left value
     * @param comparison the sign
     * @param right      the right value
     * @return whether the comparison holds
     * @throws ExecutionException when the sign orders the values and one of them is not a number
     */
    static boolean compare(String feed, Object left, Comparison comparison, Object right) {
        BigDecimal a = number(left);
        BigDecimal b = number(right);
        if (a != null && b != null) {
            return holds(comparison, a.compareTo(b));
        }
        return switch (comparison) {
            case EQUAL -> Objects.equals(left, right);
            case NOT_EQUAL -> !Objects.equals(left, right);
            default -> throw new ExecutionException("The stop of the feed '" + feed + "' orders "
                    + (a == null && b == null ? "two values that are not numbers"
                    : "a " + (a == null ? "left" : "right") + " value that is not a number")
                    + ": " + comparison.sign() + " compares numbers only");
        };
    }

    private static boolean holds(Comparison comparison, int order) {
        return switch (comparison) {
            case EQUAL -> order == 0;
            case NOT_EQUAL -> order != 0;
            case LESS -> order < 0;
            case LESS_OR_EQUAL -> order <= 0;
            case GREATER -> order > 0;
            case GREATER_OR_EQUAL -> order >= 0;
        };
    }

    /**
     * The value as a number: a number, or a text that reads as one.
     *
     * @param value the value
     * @return the number, or {@code null} when the value is not one
     */
    static BigDecimal number(Object value) {
        return switch (value) {
            case BigDecimal decimal -> decimal;
            case Double number when number.isNaN() || number.isInfinite() -> null;
            case Float number when number.isNaN() || number.isInfinite() -> null;
            case Number number -> new BigDecimal(number.toString());
            case CharSequence text -> {
                String trimmed = text.toString().strip();
                yield NUMBER.matcher(trimmed).matches() ? new BigDecimal(trimmed) : null;
            }
            case null, default -> null;
        };
    }
}
