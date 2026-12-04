package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A query that gives the value of an expression, as text. With an input, the expression reads the input's result by
 * a name.
 *
 * @param input      the query whose result the expression reads, or {@code null} for none
 * @param bind       the name the expression reads the input's result by, or {@code null} for none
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
     * @throws IllegalArgumentException if the name is blank
     */
    public Eval {
        ModelCollections.optionalName(bind, "bind");
        Objects.requireNonNull(expression, "expression");
    }
}
