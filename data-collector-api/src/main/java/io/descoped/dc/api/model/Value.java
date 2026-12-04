package io.descoped.dc.api.model;

/**
 * Text of a specification that is evaluated, and how: a {@link Template} gives text, an {@link Expression} gives a
 * value with its type. Which of the two a field holds is what the author wrote.
 */
public sealed interface Value permits Template, Expression {

    /**
     * The text as the author wrote it.
     *
     * @return the text
     */
    String text();
}
