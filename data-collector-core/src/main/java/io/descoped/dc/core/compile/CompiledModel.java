package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Journey;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.signing.SignerProviders;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The compile of the model of a specification: what a run needs of it, compiled
 * once when the worker is built, and the diagnostics of what in it does not fit or does not compile. It has six
 * steps, and a step runs only when the one before it found no error, so such an error hides what a later step would
 * find; the warnings of an earlier step come first:
 * <ol>
 *   <li>the conformance of the specification: each feature its {@code uses} names is one dc has, in a version it
 *       reads, and {@code api} is named ({@code ModelFeatures}, codes {@code spec.*});</li>
 *   <li>the checks on the model ({@link ModelChecks}, codes {@code check.*}), of a crawl ({@code CrawlChecks},
 *       codes of {@link CrawlCodes}) and of a journey ({@code JourneyChecks}, codes of {@link JourneyCodes});</li>
 *   <li>the limits of dc ({@code ModelLimits}, codes of {@link LimitCodes}, and {@code spec.not-in-uses} for a
 *       query whose language the uses line does not name);</li>
 *   <li>the queries a run evaluates and the calls of functions its values make ({@code ModelTexts}, codes
 *       {@code query.*}, {@code function.*} and {@code spec.not-in-uses} for a call of a provider the uses line does
 *       not name): the table of queries ({@link CompiledQueries}), each query compiled by its language, and each call
 *       checked against the function providers, and each fetcher against the fetcher providers;</li>
 *   <li>the names the values, the bindings and the queries read, each seen where it is read, and the paging value
 *       each feed's URL reads ({@code ModelVariables}, codes of {@link VariableCodes});</li>
 *   <li>a journey, which dc does not run yet ({@link LimitCodes#JOURNEY_NOT_BUILT}).</li>
 * </ol>
 * Every address is in the model's terms, as the source map of a text finds it. The compile is a pure function of the
 * model, the query languages dc has ({@link QueryLanguages#installed()}) and the function providers
 * ({@link FunctionProviders#installed()}): it looks at each record of the model a bounded number of times, and loads
 * nothing by a name of the model; a query's language and a call's function are looked up among the providers only.
 *
 * @param queries     the compiled queries; empty when a step before the texts found an error, and without the queries
 *                    that do not compile
 * @param diagnostics the diagnostics, those of each step in the order it found them
 */
public record CompiledModel(CompiledQueries queries, List<Diagnostic> diagnostics) {

    /**
     * Creates the compile, with an unmodifiable copy of the diagnostics.
     *
     * @param queries     the compiled queries
     * @param diagnostics the diagnostics
     */
    public CompiledModel {
        Objects.requireNonNull(queries, "queries");
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Checks and compiles a model that is run with the defaults of its parameters.
     *
     * @param model the model
     * @return the tables and the diagnostics
     * @throws NullPointerException if the model is {@code null}
     */
    public static CompiledModel compile(Specification model) {
        return compile(model, Map.of());
    }

    /**
     * Checks and compiles a model.
     *
     * @param model     the model
     * @param parameters the values given for the specification's parameters, as text
     * @return the tables and the diagnostics
     * @throws NullPointerException  if the model or the values are {@code null}
     * @throws IllegalStateException if two providers of a query language, or of functions, give one name, or one
     *                               gives a name that is not one
     */
    public static CompiledModel compile(Specification model, Map<String, String> parameters) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(parameters, "parameters");
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.installed();
        LanguageFeatures features = LanguageFeatures.installed();
        List<Diagnostic> diagnostics = new ArrayList<>(ModelFeatures.check(model, features));
        if (hasErrors(diagnostics)) {
            return failed(languages, diagnostics);
        }
        diagnostics.addAll(ModelChecks.check(model));
        diagnostics.addAll(CrawlChecks.check(model));
        diagnostics.addAll(JourneyChecks.check(model));
        if (hasErrors(diagnostics)) {
            return failed(languages, diagnostics);
        }
        diagnostics.addAll(ModelLimits.check(model, languages, features));
        if (hasErrors(diagnostics)) {
            return failed(languages, diagnostics);
        }
        TextTable table = ModelTexts.compile(model, languages, functions, SignerProviders.installed(),
                FetcherProviders.installed(), features);
        diagnostics.addAll(table.diagnostics());
        if (!hasErrors(diagnostics)) {
            diagnostics.addAll(ModelVariables.check(model, Map.copyOf(parameters)));
        }
        if (!hasErrors(diagnostics)) {
            model.functions().values().stream().filter(Journey.class::isInstance).forEach(journey -> diagnostics.add(
                    Diagnostic.error(LimitCodes.JOURNEY_NOT_BUILT, StepAddress.of(journey.id()), null, "The journey "
                            + journey.id() + " is read and checked, and dc runs no journey yet")));
        }
        return new CompiledModel(table.queries(), diagnostics);
    }

    private static CompiledModel failed(QueryLanguages languages, List<Diagnostic> diagnostics) {
        return new CompiledModel(CompiledQueries.of(languages, Map.of()), diagnostics);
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
