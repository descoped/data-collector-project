package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A query that gives the value of an expression, with its type. With an input, the expression reads the input's
 * result, with its type, by a name: the input and the name go together, both or neither.
 *
 * @param input      the query whose result the expression reads, or {@code null} for none
 * @param bind       the name the expression reads the input's result by, or {@code null} when there is no input
 * @param expression the expression
 */
public record Eval(Query input, String bind, Expression expression) implements Query {

    /**
     * Creates the query.
     *
     * @param input      the query whose result the expression reads, or {@code null}
     * @param bind       the name of the input's result, or {@code null}
     * @param expression the expression
     * @throws NullPointerException     if the expression is {@code null}
     * @throws IllegalArgumentException if the name is blank, or if there is an input without a name or a name without
     *                                  an input
     */
    public Eval {
        ModelCollections.optionalName(bind, "bind");
        if ((input == null) != (bind == null)) {
            throw new IllegalArgumentException("an input and the name it is read by go together");
        }
        Objects.requireNonNull(expression, "expression");
    }
}
