package io.descoped.dc.api.node;

/**
 * Text of a specification that the engine evaluates, and how: a {@link Template} gives text, an {@link Expression}
 * gives a value. Which of the two a property holds is in its type.
 */
public sealed interface Value permits Template, Expression {

    /**
     * The text as the specification gives it.
     *
     * @return the text
     */
    String text();
}
