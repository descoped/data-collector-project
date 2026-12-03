package io.descoped.dc.api.node;

/**
 * The condition that ends a pagination: {@link WhenVariableIsNull} or {@link WhenExpressionIsTrue}.
 */
public sealed interface Condition extends Base permits WhenVariableIsNull, WhenExpressionIsTrue {
}
