package io.descoped.dc.core.language;

import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Version;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The features of the language dc has, each with its version: the core and {@code api}, which dc builds in, every
 * query language a provider gives, and every provider of functions. A specification's {@code uses} line is checked
 * against them. A name that a query language and a
 * provider of functions both give is refused, as two providers of one kind are.
 */
public final class LanguageFeatures {

    private final Map<String, Feature> byName;

    private LanguageFeatures(Map<String, Feature> byName) {
        this.byName = Collections.unmodifiableMap(byName);
    }

    /**
     * The features of the installed providers.
     *
     * @return the features
     * @throws IllegalStateException if the providers are refused, or a query language and a provider of functions
     *                               give one name
     */
    public static LanguageFeatures installed() {
        return of(QueryLanguages.installed(), FunctionProviders.installed());
    }

    /**
     * The features of the given providers.
     *
     * @param languages the query languages
     * @param functions the providers of functions
     * @return the features
     * @throws IllegalStateException if a query language and a provider of functions give one name
     */
    static LanguageFeatures of(QueryLanguages languages, FunctionProviders functions) {
        Map<String, Feature> byName = new LinkedHashMap<>();
        for (Feature feature : Language.BUILT_IN.features()) {
            byName.put(feature.name(), feature);
        }
        for (String name : languages.names()) {
            byName.put(name, queryLanguage(languages.find(name)));
        }
        for (String name : functions.providers()) {
            if (byName.containsKey(name)) {
                throw new IllegalStateException("A query language and a function provider give the name '" + name
                        + "': a feature has one name");
            }
            byName.put(name, functions(name, functions));
        }
        return new LanguageFeatures(byName);
    }

    /**
     * The features, the core and {@code api} first, then the query languages and the providers of functions, each
     * sorted by name.
     *
     * @return the features
     */
    public List<Feature> features() {
        return List.copyOf(byName.values());
    }

    /**
     * A feature by its name.
     *
     * @param name the name
     * @return the feature, or empty when dc does not have it
     */
    public Optional<Feature> find(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    /**
     * A feature's version as the model holds it.
     *
     * @param feature the feature
     * @return the version
     */
    public static FeatureVersion version(Feature feature) {
        return new FeatureVersion(feature.version().major(), feature.version().minor());
    }

    private static Version version(FeatureVersion version) {
        return new Version(version.major(), version.minor());
    }

    private static Feature queryLanguage(QueryLanguage language) {
        List<DiagnosticCode> codes = new ArrayList<>();
        codes.add(new DiagnosticCode("query.syntax", "A query the language does not read."));
        codes.add(new DiagnosticCode("query.not-a-split", "The split of items or each that gives one value."));
        if (language.readsInput()) {
            codes.add(new DiagnosticCode("lower.input-missing", "A query with no query before it in a pipeline,"
                    + " which it reads."));
        } else {
            codes.add(new DiagnosticCode("query.template", "A ${ in the text of a query, which is never a"
                    + " template."));
            codes.add(new DiagnosticCode("lower.input-not-taken", "A query after another in a pipeline: it reads the"
                    + " document at hand."));
        }
        if (language.takesBindings()) {
            codes.add(new DiagnosticCode("query.binding-name", "A binding whose name the query cannot read as"
                    + " $name."));
            codes.add(new DiagnosticCode("query.binding-out-of-scope", "A binding on the split of an each, or on a"
                    + " query under it."));
            codes.add(new DiagnosticCode("model.duplicate-binding", "Two bindings of a query with the same name."));
        } else {
            codes.add(new DiagnosticCode("lower.bindings-not-taken", "A binding on a query of the language, which"
                    + " takes none."));
        }
        return Feature.queryLanguage(language.name(), version(language.version()), language.title(),
                language.meaning(), language.gives(), language.takesBindings(), codes);
    }

    private static Feature functions(String name, FunctionProviders functions) {
        List<FeatureFunction> schema = new ArrayList<>();
        functions.schema(name).forEach((function, provided) -> schema.add(function(function, provided)));
        return Feature.functions(name, version(functions.version(name)), functions.meaning(name), schema, List.of(
                new DiagnosticCode("function.unknown", "A call of a function the provider does not give."),
                new DiagnosticCode("function.arguments", "A call that gives another number of arguments than the"
                        + " function takes.")));
    }

    private static FeatureFunction function(String name, ProvidedFunction provided) {
        return new FeatureFunction(name, provided.meaning(), provided.arguments().stream()
                .map(argument -> new FeatureFunction.Argument(argument.name(), argument.type(), argument.meaning()))
                .toList(), provided.gives());
    }
}
