package io.descoped.dc.api.node;

/**
 * A node that marks an entry's position as completed and publishes the buffered content of the positions that are
 * completed in sequence order.
 *
 * @param positionVariableExpression the expression that gives the position
 */
public record Publish(Expression positionVariableExpression) implements Node {
}
