package io.descoped.dc.server.specification;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;

import java.util.List;

/**
 * The text of a specification, read and checked ({@link SpecificationBody#check(String, String)}): its model, when
 * nothing in it is an error, and every diagnostic, each with its place in the text where one is known.
 *
 * @param model       the model, or {@code null} when a diagnostic is an error
 * @param diagnostics the diagnostics, errors and warnings, in the order they were found; each has its origin (the
 *                    file, the line and the column) where its place in the text is known
 */
public record CheckedSpecification(Specification model, List<Diagnostic> diagnostics) {

    /**
     * Creates the result, with an unmodifiable copy of the diagnostics.
     *
     * @param model       the model, or {@code null}
     * @param diagnostics the diagnostics
     * @throws IllegalArgumentException if there is a model and an error, or neither
     */
    public CheckedSpecification {
        diagnostics = List.copyOf(diagnostics);
        if ((model == null) != diagnostics.stream().anyMatch(Diagnostic::isError)) {
            throw new IllegalArgumentException("A checked specification has a model or an error");
        }
    }

    /**
     * Whether a diagnostic is an error, so that the specification does not run.
     *
     * @return {@code true} when one is, and there is no model
     */
    public boolean hasErrors() {
        return model == null;
    }
}
