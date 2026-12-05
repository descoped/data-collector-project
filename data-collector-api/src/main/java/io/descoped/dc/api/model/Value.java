package io.descoped.dc.api.model;

/**
 * A value of a specification, and how it is evaluated: a {@link Template} gives text, an {@link Expression} gives a
 * value with its type, and a {@link Literal} is a whole number or a boolean as written. Which of them a field holds is
 * what the author wrote. A field that needs text writes a value that is not text as its text.
 */
public sealed interface Value permits Template, Expression, Literal {

    /**
     * The text as the author wrote it.
     *
     * @return the text
     */
    String text();
}
