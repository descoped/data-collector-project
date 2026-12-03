package io.descoped.dc.api.node;

/**
 * A condition that holds when the variable it names is absent or {@code null}.
 *
 * @param identifier the variable's name
 */
public record WhenVariableIsNull(String identifier) implements Condition {
}
