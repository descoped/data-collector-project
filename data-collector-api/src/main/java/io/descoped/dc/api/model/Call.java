package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;

/**
 * A step that calls a function of the specification, given by its id, with arguments.
 *
 * @param target    the id of the function called
 * @param arguments the arguments, the query that gives each by name, in the order written: the order in which they
 *                  are given
 * @param require   the names of the variables that must have a value for the call to run, in the order written
 */
public record Call(String target, Map<String, Query> arguments, List<String> require) implements Step {

    /**
     * Creates the call, with unmodifiable copies of its arguments and names, in the order given.
     *
     * @param target    the id of the function called
     * @param arguments the arguments by name
     * @param require   the names of the variables that must have a value
     * @throws NullPointerException     if a part is {@code null}, or the arguments or the names hold {@code null}
     * @throws IllegalArgumentException if the target or a name is blank
     */
    public Call {
        ModelCollections.name(target, "target");
        arguments = ModelCollections.map(arguments, "arguments");
        require = ModelCollections.names(require, "require");
    }

    /**
     * {@code Call}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Call";
    }
}
