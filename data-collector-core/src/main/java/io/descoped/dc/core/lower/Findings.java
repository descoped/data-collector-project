package io.descoped.dc.core.lower;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.List;

/**
 * The diagnostics of one lowering, in the order it finds them.
 */
final class Findings {

    private final List<Diagnostic> diagnostics = new ArrayList<>();

    /**
     * Adds an error.
     *
     * @param code    the code, one of {@link LoweringCodes}
     * @param address the address of the step or the part, or {@code null} for the specification
     * @param field   the field, or {@code null} for the whole step
     * @param message the message, which never holds the text of a template, an expression or a query
     */
    void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }

    List<Diagnostic> diagnostics() {
        return diagnostics;
    }
}
