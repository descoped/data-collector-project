package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Values of the model as today's nodes hold them: a template as its text, an expression as its text written
 * <code>${...}</code>, and a duration as a whole amount of one time unit.
 */
final class Values {

    // the units a duration is given in, the largest first; a duration is a whole number of the last
    private static final List<TimeUnit> UNITS = List.of(TimeUnit.HOURS, TimeUnit.MINUTES, TimeUnit.SECONDS,
            TimeUnit.MILLISECONDS, TimeUnit.MICROSECONDS, TimeUnit.NANOSECONDS);

    private Values() {
    }

    /**
     * A value as today's nodes hold text: a template as written, an expression in <code>${</code> and <code>}</code>.
     *
     * @param value the value, or {@code null}
     * @return the text, or {@code null} for {@code null}
     */
    static String text(Value value) {
        return switch (value) {
            case null -> null;
            case Template template -> template.text();
            case Expression expression -> expression(expression).text();
        };
    }

    /**
     * A value as today's template node.
     *
     * @param value the value
     * @return the template
     */
    static io.descoped.dc.api.node.Template template(Value value) {
        return new io.descoped.dc.api.node.Template(text(value));
    }

    /**
     * An expression as today's expression node, which holds it in <code>${</code> and <code>}</code>.
     *
     * @param expression the expression
     * @return the node
     */
    static io.descoped.dc.api.node.Expression expression(Expression expression) {
        return new io.descoped.dc.api.node.Expression("${" + expression.text() + "}");
    }

    /**
     * The values of headers as text, in order.
     *
     * @param headers the values by header name
     * @return the texts by header name
     */
    static Map<String, List<String>> headers(Map<String, List<Value>> headers) {
        Map<String, List<String>> texts = new LinkedHashMap<>();
        headers.forEach((name, values) -> texts.put(name, values.stream().map(Values::text).toList()));
        return texts;
    }

    /**
     * A duration as a whole amount of the largest unit it is a whole number of.
     *
     * @param duration the duration
     * @return the amount, or empty when the amount does not fit an {@code int}
     */
    static Optional<Amount> amount(Duration duration) {
        for (TimeUnit unit : UNITS) {
            Duration one = Duration.of(1, unit.toChronoUnit());
            try {
                long amount = duration.dividedBy(one);
                if (one.multipliedBy(amount).equals(duration)) {
                    return amount <= Integer.MAX_VALUE ? Optional.of(new Amount((int) amount, unit)) : Optional.empty();
                }
            } catch (ArithmeticException e) {
                // too many of the unit for a long: too many for an int as well
                return Optional.empty();
            }
        }
        // not reached: every duration is a whole number of nanoseconds
        return Optional.empty();
    }

    /**
     * A whole amount of one time unit.
     *
     * @param amount the amount
     * @param unit   the unit
     */
    record Amount(int amount, TimeUnit unit) {
    }
}
