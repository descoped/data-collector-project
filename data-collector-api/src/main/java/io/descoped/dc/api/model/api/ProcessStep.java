package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * A step that runs a processor, named by its provider, on the document. Its kind is {@code Process}.
 *
 * @param processor the name of the processor
 * @param yields    the names of the variables the processor gives, in the order written
 */
public record ProcessStep(String processor, List<String> yields) implements Step {

    /**
     * Creates the step, with an unmodifiable copy of its names, in the order given.
     *
     * @param processor the name of the processor
     * @param yields    the names of the variables the processor gives
     * @throws NullPointerException     if a part is {@code null}, or the names hold {@code null}
     * @throws IllegalArgumentException if the processor or a name is blank
     */
    public ProcessStep {
        ModelCollections.name(processor, "processor");
        yields = ModelCollections.names(yields, "yields");
    }

    /**
     * {@code Process}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Process";
    }
}
