package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;

import java.util.List;

/**
 * What {@link SpecificationReader} read from a text: the model and its places in the text when the text has no
 * mistake, and the diagnostics otherwise.
 *
 * @param specification the model, or {@code null} when there is a diagnostic
 * @param diagnostics   the mistakes, in the order of the text: the parser's, or, when the parser found none, what the
 *                      model cannot hold; empty when there is a model
 * @param places        the places in the text of the model's functions, steps and fields, or {@code null} when
 *                      there is no model
 */
public record ReadResult(Specification specification, List<Diagnostic> diagnostics, TextPlaces places) {

    /**
     * Creates the result; the list is copied.
     *
     * @param specification the model, or {@code null}
     * @param diagnostics   the mistakes
     * @param places        the places in the text, or {@code null}
     * @throws NullPointerException     if the diagnostics are {@code null} or hold {@code null}
     * @throws IllegalArgumentException if there is a model without its places or places without their model,
     *                                  or both a model and a diagnostic, or neither
     */
    public ReadResult {
        diagnostics = List.copyOf(diagnostics);
        if ((specification == null) != (places == null)) {
            throw new IllegalArgumentException("a model and its places in the text go together");
        }
        if ((specification == null) == diagnostics.isEmpty()) {
            throw new IllegalArgumentException("a result has a model or diagnostics, never both and never neither");
        }
    }

    /**
     * Whether the text has a mistake.
     *
     * @return {@code true} when there is a diagnostic, and so no model
     */
    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }
}
