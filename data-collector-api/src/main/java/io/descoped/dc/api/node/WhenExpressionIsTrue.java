package io.descoped.dc.api.node;

/**
 * A condition that holds when its expression evaluates to {@code true}.
 *
 * @param identifier the expression
 */
public record WhenExpressionIsTrue(Expression identifier) implements Condition {
}
