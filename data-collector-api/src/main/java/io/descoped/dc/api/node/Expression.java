package io.descoped.dc.api.node;

import java.util.Objects;

/**
 * One expression of the expression language, which gives a value with its type.
 *
 * @param text the expression's text
 */
public record Expression(String text) implements Value {

    /**
     * Creates the expression.
     *
     * @param text the expression's text
     * @throws NullPointerException if the text is {@code null}
     */
    public Expression {
        Objects.requireNonNull(text, "text");
    }
}
