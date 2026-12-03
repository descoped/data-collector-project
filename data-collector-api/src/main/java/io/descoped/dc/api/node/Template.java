package io.descoped.dc.api.node;

import java.util.Objects;

/**
 * Text that may hold expressions ({@code ${...}}): each expression is replaced by its value, and the text around it
 * is kept. A text without an expression is used as it is.
 *
 * @param text the text
 */
public record Template(String text) implements Value {

    /**
     * Creates the template.
     *
     * @param text the text
     * @throws NullPointerException if the text is {@code null}
     */
    public Template {
        Objects.requireNonNull(text, "text");
    }
}
