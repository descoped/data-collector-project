package io.descoped.dc.api.model;

/**
 * A query that gives the value of a name the step sees, with its type: a parameter, an item's {@code key} or one of
 * its variables. In a call, {@code call f(id)} gives the parameter {@code id} the value of the name {@code id}.
 *
 * @param name the name
 */
public record Reference(String name) implements Query {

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
