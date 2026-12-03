package io.descoped.dc.api.node;

import java.util.Map;

/**
 * A jq query on a JSON document. Its text is the query as it is written: it is not a template, and a value of the run
 * reaches it through a binding.
 *
 * @param expression the jq query
 * @param bindings   the variables of the run the query reads, by the name the query gives each: the binding
 *                   {@code name} to {@code variable} is {@code $name} in the query, with the value of the run's
 *                   variable {@code variable}; in the order given, never {@code null}
 */
public record JqPath(String expression, Map<String, String> bindings) implements Query {

    /**
     * Creates the query, with an unmodifiable copy of its bindings, in the order given.
     *
     * @param expression the jq query
     * @param bindings   the bindings, or {@code null} for none
     */
    public JqPath {
        bindings = NodeCollections.map(bindings);
    }
}
