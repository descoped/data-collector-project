package io.descoped.dc.server.specification;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.TextPlace;
import io.descoped.dc.dsl.model.TextPlaces;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where in the text the diagnostics of a check are: each gets its place, the file, the line and the column, where one
 * is known, and is otherwise as the check gave it. A diagnostic has an address in the model's terms, which the places
 * of the text find: the part its field names, or else the step or the function its address names (a call path is found
 * in its last function). One without an address is about the specification itself: its field names the topic, the URL
 * of the source, a header of the source, a block of limits of the source, a parameter, the uses line (for what it
 * lacks) or a feature it names, whose line or text is its place; any other has no place.
 */
final class DiagnosticPlaces {

    private static final Pattern SOURCE_HEADER = Pattern.compile("source\\.headers\\[([^\\]]+)](?:\\[(\\d+)])?");
    private static final Pattern PARAMETER = Pattern.compile("parameters\\[([^\\]]+)]");
    private static final Pattern USES = Pattern.compile("uses\\[([^\\]]+)]");
    private static final Pattern LIMITS_FOR = Pattern.compile("source\\.limitsFor\\[(\\d+)](?:\\..*)?");

    private DiagnosticPlaces() {
    }

    /**
     * The diagnostics of a check, in its order, each with its place in the text where one is known.
     *
     * @param check     the check of the model the text was read into
     * @param places    the places of the text
     * @return the diagnostics
     */
    static List<Diagnostic> of(SpecificationCheck check, TextPlaces places) {
        List<Diagnostic> placed = new ArrayList<>();
        for (Diagnostic diagnostic : check.diagnostics()) {
            placed.add(place(diagnostic, places).map(place -> at(diagnostic, place)).orElse(diagnostic));
        }
        return placed;
    }

    // the part the field names, or the step or function of the address
    private static Optional<TextPlace> place(Diagnostic diagnostic, TextPlaces places) {
        StepAddress address = diagnostic.address();
        if (address == null) {
            return specification(diagnostic.field(), places);
        }
        if (diagnostic.field() != null) {
            Optional<TextPlace> field = places.find(address.part(diagnostic.field()));
            if (field.isPresent()) {
                return field;
            }
        }
        return places.find(address);
    }

    // a part of the specification itself, by its field: topic, source.url, source.signer, source.headers[name] or
    // source.headers[name][i], uses (what the line lacks), uses[feature], parameters[name]
    private static Optional<TextPlace> specification(String field, TextPlaces places) {
        if (field == null) {
            return Optional.empty();
        }
        if (field.equals("topic")) {
            return places.topic();
        }
        if (field.equals("source.url")) {
            return places.sourceUrl();
        }
        if (field.equals("source.signer")) {
            return places.signer();
        }
        if (field.equals("uses")) {
            return places.uses();
        }
        if (field.equals("source.limits") || field.startsWith("source.limits.")) {
            return places.limits();
        }
        Matcher limitsFor = LIMITS_FOR.matcher(field);
        if (limitsFor.matches()) {
            return places.limitsFor(Integer.parseInt(limitsFor.group(1)));
        }
        Matcher header = SOURCE_HEADER.matcher(field);
        if (header.matches()) {
            return places.header(header.group(1), header.group(2) == null ? 0 : Integer.parseInt(header.group(2)));
        }
        Matcher use = USES.matcher(field);
        if (use.matches()) {
            return places.use(use.group(1));
        }
        Matcher parameter = PARAMETER.matcher(field);
        return parameter.matches() ? places.parameter(parameter.group(1)) : Optional.empty();
    }

    private static Diagnostic at(Diagnostic diagnostic, TextPlace place) {
        return new Diagnostic(diagnostic.severity(), diagnostic.code(), diagnostic.address(), diagnostic.field(),
                diagnostic.range(), diagnostic.message(), place.place());
    }
}
