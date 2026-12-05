package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Comparison;
import io.descoped.dc.api.model.Stop;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

/**
 * The {@code stop when} of a feed: two values of a page compared. Two numbers compare as numbers, whatever their
 * types ({@code 2} and {@code 2.0} are equal); two texts compare as texts, by their characters; booleans and
 * {@code null} compare only with {@code =} and {@code !=}. A number and a text, or any other mix, compare only with
 * {@code =} and {@code !=}, where they are never equal; with another sign they fail the page.
 */
final class Stops {

    private Stops() {
    }

    /**
     * Whether the stop holds on a page.
     *
     * @param stop      the stop
     * @param queries   the queries of the run
     * @param document  the page's document
     * @param body      the page's response body
     * @param variables the page's variables
     * @return whether it holds
     */
    static boolean holds(Stop stop, QueryRunner queries, Doc document, byte[] body, Map<String, Object> variables) {
        Object left = queries.value(stop.left(), document, body, variables);
        Object right = queries.value(stop.right(), document, body, variables);
        return compare(left, stop.comparison(), right);
    }

    /**
     * Compares two values.
     *
     * @param left       the left value
     * @param comparison the sign
     * @param right      the right value
     * @return whether the comparison holds
     * @throws ExecutionException when the values cannot be ordered and the sign orders them
     */
    static boolean compare(Object left, Comparison comparison, Object right) {
        if (left instanceof Number a && right instanceof Number b) {
            return holds(comparison, decimal(a).compareTo(decimal(b)));
        }
        if (left instanceof CharSequence a && right instanceof CharSequence b) {
            return holds(comparison, a.toString().compareTo(b.toString()));
        }
        return switch (comparison) {
            case EQUAL -> Objects.equals(left, right);
            case NOT_EQUAL -> !Objects.equals(left, right);
            default -> throw new ExecutionException("stop when " + shown(left) + " " + comparison.sign() + " "
                    + shown(right) + ": only two numbers or two texts are ordered");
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

    private static BigDecimal decimal(Number number) {
        return number instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
    }

    // a value in a message: its kind, never the value itself, which may be a secret
    private static String shown(Object value) {
        return switch (value) {
            case null -> "null";
            case Number _ -> "a number";
            case CharSequence _ -> "a text";
            case Boolean _ -> "a boolean";
            default -> "a list or an object";
        };
    }
}
