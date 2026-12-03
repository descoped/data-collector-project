package io.descoped.dc.api.node;

/**
 * A condition that holds when its expression evaluates to {@code true}.
 *
 * @param expression the expression
 */
public record WhenExpressionIsTrue(Expression expression) implements Condition {
}
