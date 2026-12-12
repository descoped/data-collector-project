package io.descoped.dc.dsl.model.draft;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.model.PrintNotes;

import java.util.List;
import java.util.Objects;

/**
 * A draft of a specification: its model, the notes that the printer prints as comments
 * ({@link io.descoped.dc.dsl.model.SpecificationPrinter#print(Specification, io.descoped.dc.dsl.language.Language,
 * PrintNotes)}), and the warnings of what a person must act on before it runs ({@link DraftCodes}).
 *
 * @param specification the model
 * @param notes         the notes, each a comment before the statement at its place
 * @param warnings      the warnings, in the order of the model; each a {@link Diagnostic.Severity#WARNING}
 */
public record Draft(Specification specification, PrintNotes notes, List<Diagnostic> warnings) {

    /**
     * Creates the draft; the list is copied.
     *
     * @param specification the model
     * @param notes         the notes
     * @param warnings      the warnings
     * @throws NullPointerException if a field is {@code null}, or the list holds {@code null}
     */
    public Draft {
        Objects.requireNonNull(specification, "specification");
        Objects.requireNonNull(notes, "notes");
        warnings = List.copyOf(warnings);
    }

    /**
     * The codes of the warnings, in order.
     *
     * @return the codes
     */
    public List<String> codes() {
        return warnings.stream().map(Diagnostic::code).toList();
    }
}
