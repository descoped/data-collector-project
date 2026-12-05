package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryLanguages;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The compile of the model of a specification: what a run needs of it, compiled
 * once when the worker is built, and the diagnostics of what in it does not fit or does not compile. It has four
 * steps, and a step runs only when the one before it found no error, so such an error hides what a later step would
 * find; the warnings of an earlier step come first:
 * <ol>
 *   <li>the checks on the model ({@link ModelChecks}, codes {@code check.*});</li>
 *   <li>the limits of dc ({@code ModelLimits}, codes of {@link LimitCodes}, and {@code query.unknown-language} for a
 *       query whose language no provider has);</li>
 *   <li>the texts and queries a run evaluates ({@code ModelTexts}, codes {@code expression.*} and
 *       {@code query.*}): the table of texts ({@link CompiledTexts}) and the table of queries
 *       ({@link CompiledQueries}), each query compiled by its language;</li>
 *   <li>the variables the texts, the bindings and the {@code require} names read, each set where it is read on every
 *       call path from the start function, and the paging value each feed's URL reads ({@code ModelVariables}, codes
 *       of {@link VariableCodes}).</li>
 * </ol>
 * Every address is in the model's terms, as the source map of a text finds it. The compile is a pure function of the
 * model and the query languages dc has ({@link QueryLanguages#installed()}): it looks at each record of the model a
 * bounded number of times, and loads nothing by a name of the model; a query's language is looked up among the
 * providers only.
 *
 * @param texts       the compiled texts; empty when a step before the texts found an error, and without the texts
 *                    that do not compile
 * @param queries     the compiled queries; empty when a step before the texts found an error, and without the queries
 *                    that do not compile
 * @param diagnostics the diagnostics, those of each step in the order it found them
 */
public record CompiledModel(CompiledTexts texts, CompiledQueries queries, List<Diagnostic> diagnostics) {

    /**
     * Creates the compile, with an unmodifiable copy of the diagnostics.
     *
     * @param texts       the compiled texts
     * @param queries     the compiled queries
     * @param diagnostics the diagnostics
     */
    public CompiledModel {
        Objects.requireNonNull(texts, "texts");
        Objects.requireNonNull(queries, "queries");
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Checks and compiles a model that is run without variables given to the worker.
     *
     * @param model the model
     * @return the tables and the diagnostics
     * @throws NullPointerException if the model is {@code null}
     */
    public static CompiledModel compile(Specification model) {
        return compile(model, Set.of());
    }

    /**
     * Checks and compiles a model.
     *
     * @param model     the model
     * @param variables the names of the variables given to the worker, which the run's variables hold beside the
     *                  specification's
     * @return the tables and the diagnostics
     * @throws NullPointerException  if the model or the names are {@code null}
     * @throws IllegalStateException if two providers of a query language give one name, or one gives a name that is
     *                               not one
     */
    public static CompiledModel compile(Specification model, Set<String> variables) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(variables, "variables");
        QueryLanguages languages = QueryLanguages.installed();
        List<Diagnostic> diagnostics = new ArrayList<>(ModelChecks.check(model));
        if (hasErrors(diagnostics)) {
            return failed(languages, diagnostics);
        }
        diagnostics.addAll(ModelLimits.check(model, languages));
        if (hasErrors(diagnostics)) {
            return failed(languages, diagnostics);
        }
        TextTable table = ModelTexts.compile(model, languages);
        diagnostics.addAll(table.diagnostics());
        if (!hasErrors(diagnostics)) {
            diagnostics.addAll(ModelVariables.check(model, table, Set.copyOf(variables)));
        }
        return new CompiledModel(table.texts(), table.queries(), diagnostics);
    }

    private static CompiledModel failed(QueryLanguages languages, List<Diagnostic> diagnostics) {
        return new CompiledModel(CompiledTexts.of(Map.of(), Map.of()), CompiledQueries.of(languages, Map.of()),
                diagnostics);
    }

    private static boolean hasErrors(List<Diagnostic> diagnostics) {
        return diagnostics.stream().anyMatch(Diagnostic::isError);
    }

    /**
     * Whether a diagnostic is an error, so that the specification does not run.
     *
     * @return {@code true} when one is
     */
    public boolean hasErrors() {
        return hasErrors(diagnostics);
    }
}
