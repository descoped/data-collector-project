package io.descoped.dc.api.plan;

import java.util.List;

/**
 * The result of {@link Plans#compile(io.descoped.dc.api.Specification)}: the plan, and the diagnostics the compile
 * found. An error stops the expansion, and then there is no plan.
 *
 * @param plan        the plan, or {@code null} when the compile found an error
 * @param diagnostics the diagnostics, in the order the compile found them
 */
public record Compilation(Plan plan, List<Diagnostic> diagnostics) {

    /**
     * Creates the result, with an unmodifiable copy of the diagnostics.
     *
     * @param plan        the plan, or {@code null}
     * @param diagnostics the diagnostics
     * @throws IllegalArgumentException if there is a plan and an error, or neither a plan nor an error
     */
    public Compilation {
        diagnostics = List.copyOf(diagnostics);
        boolean hasError = diagnostics.stream().anyMatch(Diagnostic::isError);
        if ((plan == null) != hasError) {
            throw new IllegalArgumentException("A compile gives a plan, or an error");
        }
    }

    /**
     * Whether the compile found an error.
     *
     * @return {@code true} when it did, and there is no plan
     */
    public boolean hasErrors() {
        return plan == null;
    }

    /**
     * The plan.
     *
     * @return the plan
     * @throws PlanException with the diagnostics, when the compile found an error
     */
    public Plan orElseThrow() {
        if (plan == null) {
            throw new PlanException(diagnostics);
        }
        return plan;
    }
}
