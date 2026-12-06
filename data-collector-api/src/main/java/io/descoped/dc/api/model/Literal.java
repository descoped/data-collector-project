package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A value written as itself: a whole number, a {@link Long}, or a boolean, a {@link Boolean}. It gives that value with
 * its type; where a field needs text, it gives its text: the number in decimal, {@code true} or {@code false}. As a
 * query, which it is when it is the whole query ({@code stop when jq '.total' = 0}), it gives itself.
 *
 * @param value the value, a {@code Long} or a {@code Boolean}
 */
public record Literal(Object value) implements Value, Query, FunctionArgument {

    /**
     * Creates the literal.
     *
     * @param value the value
     * @throws NullPointerException     if the value is {@code null}
     * @throws IllegalArgumentException if the value is neither a {@code Long} nor a {@code Boolean}
     */
    public Literal {
        Objects.requireNonNull(value, "value");
        if (!(value instanceof Long) && !(value instanceof Boolean)) {
            throw new IllegalArgumentException("a literal is a Long or a Boolean, not a "
                    + value.getClass().getSimpleName());
        }
    }

    /**
     * The value as written: the number in decimal, {@code true} or {@code false}.
     *
     * @return the text
     */
    @Override
    public String text() {
        return value.toString();
    }

    /**
     * The kind alone: the value may be a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Literal[]";
    }
}
