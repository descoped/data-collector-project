package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.Diagnostic;

import java.util.List;

/**
 * What {@link SpecificationPrinter} printed from a model: the text when the text can say the whole model, and the
 * diagnostics otherwise.
 *
 * @param text        the text, formatted, or {@code null} when there is a diagnostic
 * @param diagnostics what the text cannot say, in the order of the model; empty when there is a text
 */
public record PrintResult(String text, List<Diagnostic> diagnostics) {

    /**
     * Creates the result; the list is copied.
     *
     * @param text        the text, or {@code null}
     * @param diagnostics what the text cannot say
     */
    public PrintResult {
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Whether the model holds something the text cannot say.
     *
     * @return {@code true} when there is a diagnostic, and so no text
     */
    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }
}
