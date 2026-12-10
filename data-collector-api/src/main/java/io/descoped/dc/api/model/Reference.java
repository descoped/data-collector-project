package io.descoped.dc.api.model;

import io.descoped.dc.api.model.core.ModelCollections;

/**
 * A query that gives the value of a name the step sees, with its type: a parameter, an item's {@code key} or one of
 * its variables. In a call, {@code call f(id)} gives the parameter {@code id} the value of the name {@code id}. As
 * an argument of a {@link FunctionCall}, it is the value of the name.
 *
 * @param name the name
 */
public record Reference(String name) implements Query, FunctionArgument {

    /**
     * Creates the query.
     *
     * @param name the name
     * @throws NullPointerException     if the name is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Reference {
        ModelCollections.name(name, "name");
    }
}
