package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * A step that splits the document into parts and runs its steps on each, one after the other. A part is not an entry
 * of the stream.
 *
 * @param split the query that splits the document
 * @param steps the steps run on each part, in order
 */
public record Each(Query split, List<Step> steps) implements Step {

    /**
     * Creates the step, with an unmodifiable copy of its steps, in the order given.
     *
     * @param split the query that splits the document
     * @param steps the steps run on each part
     * @throws NullPointerException if a part is {@code null}, or the steps hold {@code null}
     */
    public Each {
        Objects.requireNonNull(split, "split");
        steps = ModelCollections.list(steps, "steps");
    }

    /**
     * {@code Each}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Each";
    }
}
