package io.descoped.dc.core.api;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.value.Values;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

/**
 * The {@code stop when} of a feed, and the {@code wait for} of a request of a journey: two values of an answer
 * compared, by one rule whatever query gave them.
 * <ul>
 *   <li>A number is read as {@link Values#number} reads it: a number of any type ({@code 2} and {@code 2.0} are
 *       equal), and a text that reads as one; XPath, regex and CSS give text, and their {@code "10"} is the number
 *       10.</li>
 *   <li>{@code <}, {@code <=}, {@code >} and {@code >=} compare numbers only: a value that is not a number fails the
 *       page, with a message that names the feed and the side, never the value.</li>
 *   <li>{@code =} and {@code !=} compare two numbers as numbers ({@code "2"} equals {@code 2}), and any other two
 *       values as they are: a text equals the same text, a boolean the same boolean, {@code null} only {@code null}.</li>
 * </ul>
 */
public final class Stops {

    private Stops() {
    }

    /**
     * Whether the stop of a feed holds on a page.
     *
     * @param feed      the feed, whose stop is asked
     * @param queries   the queries of the run
     * @param document  the page's document
     * @param response  the page's response body
     * @param variables the page's variables
     * @return whether it holds
     * @throws RunFailedException when the stop orders a value that is not a number
     */
    static boolean holds(Feed feed, QueryRunner queries, Doc document, Doc response, Map<String, Object> variables) {
        Object left = queries.value(feed.stop().left(), document, response, variables);
        Object right = queries.value(feed.stop().right(), document, response, variables);
        return compare("The stop of the feed '" + feed.id() + "'", left, feed.stop().comparison(), right);
    }

    /**
     * Compares two values.
     *
     * @param what       what compares them, for the message of a failure: "The stop of the feed 'events'"
     * @param left       the left value
     * @param comparison the sign
     * @param right      the right value
     * @return whether the comparison holds
     * @throws RunFailedException when the sign orders the values and one of them is not a number
     */
    public static boolean compare(String what, Object left, Comparison comparison, Object right) {
        BigDecimal a = Values.number(left);
        BigDecimal b = Values.number(right);
        if (a != null && b != null) {
            return holds(comparison, a.compareTo(b));
        }
        return switch (comparison) {
            case EQUAL -> Objects.equals(left, right);
            case NOT_EQUAL -> !Objects.equals(left, right);
            default -> throw new RunFailedException(what + " orders "
                    + notNumbers(a, b) + ": " + comparison.sign() + " compares numbers only");
        };
    }

    // which of the values is not a number, for the message
    private static String notNumbers(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return "two values that are not numbers";
        }
        return "a " + (a == null ? "left" : "right") + " value that is not a number";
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
}
