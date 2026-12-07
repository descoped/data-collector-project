package io.descoped.dc.core.value;

import java.math.BigDecimal;

/**
 * A value of a run written as text, wherever a run writes one: into a template (a URL, a header, a body, a content
 * key, a state value), as a position or the position of a page, and as the input of a regex. A text is itself; a
 * number is its decimal text, with no exponent and, for a whole number, no fraction ({@code 5}, never {@code 5.0});
 * a boolean is {@code true} or {@code false}; a {@link SecretText} is refused; anything else is its
 * {@code toString()}.
 */
public final class ValueText {

    private ValueText() {
    }

    /**
     * The text of a value.
     *
     * @param value the value, or {@code null}
     * @return the text, or {@code null} for {@code null}
     */
    public static String of(Object value) {
        return switch (value) {
            case null -> null;
            case String text -> text;
            case SecretText _ -> throw new EvaluationException("A secret is written only into a request it is"
                    + " sent with: never to the stream, a page mark, a query or a log");
            case BigDecimal number -> decimal(number);
            case Double number when Double.isFinite(number) -> decimal(BigDecimal.valueOf(number));
            case Float number when Float.isFinite(number) -> decimal(new BigDecimal(Float.toString(number)));
            default -> value.toString();
        };
    }

    // without an exponent, and without zeros after the last digit of the fraction, so a whole number has no fraction
    private static String decimal(BigDecimal number) {
        return number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
    }
}
