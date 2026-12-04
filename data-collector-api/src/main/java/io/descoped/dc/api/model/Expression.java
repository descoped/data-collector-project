package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * One expression of the expression language: it gives a value with its type.
 *
 * @param text the expression, as written between <code>${</code> and <code>}</code> in a specification
 */
public record Expression(String text) implements Value {

    /**
     * Creates the expression.
     *
     * @param text the expression
     * @throws NullPointerException if the text is {@code null}
     */
    public Expression {
        Objects.requireNonNull(text, "text");
    }

    /**
     * The kind alone: the text may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Expression[]";
    }
}
