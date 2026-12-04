package io.descoped.dc.core.lower;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;

import java.util.List;

/**
 * The result of {@link Lowering#lower(io.descoped.dc.api.model.Specification)}: the specification as today's nodes,
 * with the warnings of the checks on the model, or the errors that stop the lowering.
 *
 * @param specification the specification, or {@code null} when there is an error
 * @param diagnostics   the diagnostics: the checks' in their order, then the lowering's in the order it found them;
 *                      only warnings when there is a specification
 */
public record LoweredSpecification(Specification specification, List<Diagnostic> diagnostics) {

    /**
     * Creates the result, with an unmodifiable copy of the diagnostics.
     *
     * @param specification the specification, or {@code null}
     * @param diagnostics   the diagnostics
     * @throws IllegalArgumentException if there is both a specification and an error, or neither
     */
    public LoweredSpecification {
        diagnostics = List.copyOf(diagnostics);
        boolean hasError = diagnostics.stream().anyMatch(Diagnostic::isError);
        if ((specification == null) != hasError) {
            throw new IllegalArgumentException("A lowering gives a specification, or errors");
        }
    }

    /**
     * Whether the checks or the lowering found an error.
     *
     * @return {@code true} when they did, and there is no specification
     */
    public boolean hasErrors() {
        return specification == null;
    }

    /**
     * The specification.
     *
     * @return the specification
     * @throws PlanException with the diagnostics, when there is an error
     */
    public Specification orElseThrow() {
        if (specification == null) {
            throw new PlanException(diagnostics);
        }
        return specification;
    }
}
