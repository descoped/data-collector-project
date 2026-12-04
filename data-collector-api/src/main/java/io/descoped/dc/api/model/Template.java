package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * Text that may hold expressions, each written {@code ${...}}: it gives text, with each expression replaced by its
 * value and the text around it kept. A text without an expression gives itself.
 *
 * @param text the text, with its expressions written {@code ${...}}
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

    /**
     * The kind alone: the text may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Template[]";
    }
}
