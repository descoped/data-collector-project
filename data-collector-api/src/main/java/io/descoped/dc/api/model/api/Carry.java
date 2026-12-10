package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Objects;

/**
 * A value a pass of a {@link Feed} ends with and the next pass starts from, written {@code carry name = query}: read
 * on the page where the pass ends (its next value is {@code null}, its stop holds, or it has no items), kept in the
 * pass's {@code end} record, and used by the next pass of the same values. The name is the feed's paging value, whose
 * value the next pass's first page then has, its start not evaluated; or a parameter of the specification, whose value
 * the feed then sees in the parameter's place, its start run with it, whether the feed reads it or not. A value a task
 * gives the parameter wins over the carried value for that run. A carried value is stored, so it is never secret.
 *
 * @param name  the name of the value: the paging value or a parameter of the specification
 * @param value how the value is read
 */
public record Carry(String name, CarryValue value) {

    /**
     * Creates the carried value.
     *
     * @param name  the name of the value
     * @param value how the value is read
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Carry {
        ModelCollections.name(name, "name");
        Objects.requireNonNull(value, "value");
    }
}
