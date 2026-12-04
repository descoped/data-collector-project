package io.descoped.dc.core.lower;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;

import java.util.List;

/**
 * The result of {@link Lowering#lower(io.descoped.dc.api.model.Specification)}: the specification as today's nodes,
 * or the diagnostics of what in the model they cannot hold.
 *
 * @param specification the specification, or {@code null} when there is a diagnostic
 * @param diagnostics   the diagnostics, in the order the lowering found them; empty when there is a specification
 */
public record LoweredSpecification(Specification specification, List<Diagnostic> diagnostics) {

    /**
     * Creates the result, with an unmodifiable copy of the diagnostics.
     *
     * @param specification the specification, or {@code null}
     * @param diagnostics   the diagnostics
     * @throws IllegalArgumentException if there is both a specification and a diagnostic, or neither
     */
    public LoweredSpecification {
        diagnostics = List.copyOf(diagnostics);
        if ((specification == null) == diagnostics.isEmpty()) {
            throw new IllegalArgumentException("A lowering gives a specification, or diagnostics");
        }
    }

    /**
     * Whether the lowering found something today's nodes cannot hold.
     *
     * @return {@code true} when it did, and there is no specification
     */
    public boolean hasErrors() {
        return specification == null;
    }

    /**
     * The specification.
     *
     * @return the specification
     * @throws PlanException with the diagnostics, when there is no specification
     */
    public Specification orElseThrow() {
        if (specification == null) {
            throw new PlanException(diagnostics);
        }
        return specification;
    }
}
