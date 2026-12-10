package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Map;

/**
 * A step that calls a function of the specification, given by its id, with an argument for each of its parameters.
 *
 * @param target    the id of the function called
 * @param arguments the arguments, the query that gives each parameter by its name, in the order written: each is read
 *                  in the scope of the step, from its document
 */
public record Call(String target, Map<String, Query> arguments) implements Step {

    /**
     * Creates the call, with an unmodifiable copy of its arguments, in the order given.
     *
     * @param target    the id of the function called
     * @param arguments the arguments by name
     * @throws NullPointerException     if a part is {@code null}, or the arguments hold {@code null}
     * @throws IllegalArgumentException if the target or a name is blank
     */
    public Call {
        ModelCollections.name(target, "target");
        arguments = ModelCollections.map(arguments, "arguments");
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
