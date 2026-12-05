package io.descoped.dc.server.specification;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.SourceMap;
import io.descoped.dc.dsl.model.SourcePlace;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Where in the text the diagnostics of a check are: each gets its place as its origin, the file, the line and the
 * column, where one is known, and is otherwise as the check gave it. A diagnostic has an address in the model's terms,
 * which the source map finds: the part its field names, or else the step or the function its address names (a call
 * path is found in its last function). One without an address has no place.
 */
final class DiagnosticPlaces {

    private DiagnosticPlaces() {
    }

    /**
     * The diagnostics of a check, in its order, each with its place in the text where one is known.
     *
     * @param check     the check of the model the text was read into
     * @param sourceMap the source map of the text
     * @return the diagnostics
     */
    static List<Diagnostic> of(SpecificationCheck check, SourceMap sourceMap) {
        List<Diagnostic> placed = new ArrayList<>();
        for (Diagnostic diagnostic : check.diagnostics()) {
            placed.add(place(diagnostic, sourceMap).map(place -> at(diagnostic, place)).orElse(diagnostic));
        }
        return placed;
    }

    // the part the field names, or the step or function of the address
    private static Optional<SourcePlace> place(Diagnostic diagnostic, SourceMap sourceMap) {
        StepAddress address = diagnostic.address();
        if (address == null) {
            return Optional.empty();
        }
        if (diagnostic.field() != null) {
            Optional<SourcePlace> field = sourceMap.find(address.part(diagnostic.field()));
            if (field.isPresent()) {
                return field;
            }
        }
        return sourceMap.find(address);
    }

    private static Diagnostic at(Diagnostic diagnostic, SourcePlace place) {
        return new Diagnostic(diagnostic.severity(), diagnostic.code(), diagnostic.address(), diagnostic.field(),
                diagnostic.range(), diagnostic.message(), place.origin());
    }
}
