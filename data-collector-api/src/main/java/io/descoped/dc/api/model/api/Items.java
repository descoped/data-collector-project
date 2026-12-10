package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A step that splits the document into items and runs its steps on each, in parallel. Each item is an entry of the
 * stream, at the position its key gives, and is published when its steps are done.
 *
 * @param split     the query that splits the document into items
 * @param key       the query that gives an item's key, its position in the stream, on the item; the item's steps
 *                  read it as {@code key}
 * @param variables the variables of each item, the query that gives each by name, on the item, in the order written
 * @param steps     the steps run on each item, in order
 */
public record Items(Query split, Query key, Map<String, Query> variables, List<Step> steps) implements Step {

    /**
     * Creates the step, with unmodifiable copies of its variables and steps, in the order given.
     *
     * @param split     the query that splits the document
     * @param key       the query that gives an item's key
     * @param variables the variables of each item
     * @param steps     the steps run on each item
     * @throws NullPointerException     if a part is {@code null}, or the variables or the steps hold {@code null}
     * @throws IllegalArgumentException if the name of a variable is blank
     */
    public Items {
        Objects.requireNonNull(split, "split");
        Objects.requireNonNull(key, "key");
        variables = ModelCollections.map(variables, "variables");
        steps = ModelCollections.list(steps, "steps");
    }

    /**
     * {@code Items}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Items";
    }
}
