package io.descoped.dc.api.model;

/**
 * A condition that holds when a variable has no value.
 *
 * @param variable the variable's name
 */
public record IsNull(String variable) implements Condition {

    /**
     * Creates the condition.
     *
     * @param variable the variable's name
     * @throws NullPointerException     if the name is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public IsNull {
        ModelCollections.name(variable, "variable");
    }
}
