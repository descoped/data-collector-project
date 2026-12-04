package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A condition that holds when an expression gives {@code true}. The expression must give a boolean.
 *
 * @param expression the expression
 */
public record IsTrue(Expression expression) implements Condition {

    /**
     * Creates the condition.
     *
     * @param expression the expression
     * @throws NullPointerException if the expression is {@code null}
     */
    public IsTrue {
        Objects.requireNonNull(expression, "expression");
    }
}
