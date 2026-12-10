package io.descoped.dc.core.language;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.core.connector.ConnectorProviders;
import io.descoped.dc.core.connector.ConnectorTables;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.FeatureOption;
import io.descoped.dc.dsl.language.FeatureSigner;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Version;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The features of the language dc has, each with its version: the core and the domains, which dc builds in, every
 * query language a provider gives, every provider of functions, every provider of signers, every fetcher and every
 * connector a provider gives, and the one {@link Language} of them all, which dc reads a text in ({@link #language()}). A specification's
 * {@code uses} line is checked against them. A name that two providers of different kinds both give is refused, as
 * two providers of one kind are, and so is any feature the language refuses: a name or a word another feature has.
 */
public final class LanguageFeatures {

    private final Map<String, Feature> byName;
    private final Language language;

    private LanguageFeatures(Map<String, Feature> byName) {
        this.byName = Collections.unmodifiableMap(byName);
        try {
            this.language = new Language(List.copyOf(byName.values()));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("The features cannot be one language: " + e.getMessage(), e);
        }
    }

    // the features of the providers last installed, made once for them: each kind's providers are loaded once, so the
    // language is not built again for every specification that is read or checked
    private record Installed(QueryLanguages languages, FunctionProviders functions, SignerProviders signers,
                             FetcherProviders fetchers, ConnectorProviders connectors, LanguageFeatures features) {

        boolean of(QueryLanguages languages, FunctionProviders functions, SignerProviders signers,
                   FetcherProviders fetchers, ConnectorProviders connectors) {
            return this.languages == languages && this.functions == functions && this.signers == signers
                    && this.fetchers == fetchers && this.connectors == connectors;
        }
    }

    private static final AtomicReference<Installed> INSTALLED = new AtomicReference<>();

    /**
     * The features of the installed providers, made once for each set of them and given again while the providers
     * are the same.
     *
     * @return the features
     * @throws IllegalStateException if the providers are refused, or two providers of different kinds give one name
     */
    public static LanguageFeatures installed() {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.installed();
        SignerProviders signers = SignerProviders.installed();
        FetcherProviders fetchers = FetcherProviders.installed();
        ConnectorProviders connectors = ConnectorProviders.installed();
        Installed last = INSTALLED.get();
        if (last != null && last.of(languages, functions, signers, fetchers, connectors)) {
            return last.features();
        }
        LanguageFeatures features = of(languages, functions, signers, fetchers, connectors);
        INSTALLED.set(new Installed(languages, functions, signers, fetchers, connectors, features));
        return features;
    }

    /**
     * The features of the installed providers, with more connectors beside the installed ones, made anew: a
     * connector's tests check its words beside dc's with it.
     *
     * @param connectors the connectors to add
     * @return the features
     * @throws IllegalStateException if a provider is refused, two providers give one name, or the features cannot be
     *                               one language
     */
    public static LanguageFeatures installedWith(List<ConnectorProvider> connectors) {
        List<ConnectorProvider> all = new ArrayList<>(ConnectorProviders.installed().providers());
        all.addAll(connectors);
        return of(QueryLanguages.installed(), FunctionProviders.installed(), SignerProviders.installed(),
                FetcherProviders.installed(), ConnectorProviders.of(all));
    }

    /**
     * Checks that the providers can be the features of the language together, by the rules {@link #installed()} reads
     * them with, and that each feature's document can be written. Nothing is installed: the server checks the
     * providers of a plug-in with dc's own before it installs them.
     *
     * @param languages the query languages
     * @param functions the providers of functions
     * @param signers   the providers of signers
     * @param fetchers  the providers of fetchers
     * @param connectors the providers of connectors
     * @throws IllegalStateException if a provider is refused, two providers give one name, or the features cannot be
     *                               one language
     */
    public static void check(List<QueryLanguage> languages, List<FunctionProvider> functions,
                             List<SignerProvider> signers, List<FetcherProvider> fetchers,
                             List<ConnectorProvider> connectors) {
        of(QueryLanguages.of(languages), FunctionProviders.of(functions), SignerProviders.of(signers),
                FetcherProviders.of(fetchers), ConnectorProviders.of(connectors)).features()
                .forEach(FeatureDocument::json);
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
        return of(languages, functions, SignerProviders.of(List.of()), FetcherProviders.of(List.of()),
                ConnectorProviders.of(List.of()));
    }

    /**
     * The features of the installed providers of query languages and functions, and of the given connectors.
     *
     * @param connectors the connectors
     * @return the features
     * @throws IllegalStateException if a provider is refused, two providers give one name, or the features cannot be
     *                               one language
     */
    static LanguageFeatures of(ConnectorProviders connectors) {
        return of(QueryLanguages.installed(), FunctionProviders.installed(), SignerProviders.of(List.of()),
                FetcherProviders.of(List.of()), connectors);
    }

    /**
     * The features of the given providers.
     *
     * @param languages the query languages
     * @param functions the providers of functions
     * @param signers   the providers of signers
     * @param fetchers  the providers of fetchers
     * @param connectors the providers of connectors
     * @return the features
     * @throws IllegalStateException if two providers of different kinds give one name, or the features cannot be one
     *                               language
     */
    static LanguageFeatures of(QueryLanguages languages, FunctionProviders functions, SignerProviders signers,
                               FetcherProviders fetchers, ConnectorProviders connectors) {
        Map<String, Feature> byName = new LinkedHashMap<>();
        for (Feature feature : BuiltIn.LANGUAGE.features()) {
            byName.put(feature.name(), feature);
        }
        for (String name : languages.names()) {
            byName.put(name, queryLanguage(languages.find(name)));
        }
        for (FunctionProviders.Described provider : functions.described()) {
            String name = provider.name();
            if (byName.containsKey(name)) {
                throw new IllegalStateException("A query language and a function provider give the name '" + name
                        + "': a feature has one name");
            }
            byName.put(name, functions(provider, functions));
        }
        for (SignerProviders.Described provider : signers.described()) {
            String name = provider.name();
            if (byName.containsKey(name)) {
                throw new IllegalStateException("A signer provider and a query language or a function provider give"
                        + " the name '" + name + "': a feature has one name");
            }
            byName.put(name, signers(provider, signers));
        }
        for (FetcherProviders.Described provider : fetchers.described()) {
            String name = provider.name();
            if (byName.containsKey(name)) {
                throw new IllegalStateException("A fetcher provider and a query language or a provider of functions"
                        + " or of signers give the name '" + name + "': a feature has one name");
            }
            byName.put(name, fetcher(provider));
        }
        for (ConnectorProviders.Described provider : connectors.described()) {
            String name = provider.name();
            if (byName.containsKey(name)) {
                throw new IllegalStateException("A connector provider and a query language or a provider of functions,"
                        + " of signers or of a fetcher give the name '" + name + "': a feature has one name");
            }
            byName.put(name, ConnectorTables.feature(provider));
        }
        return new LanguageFeatures(byName);
    }

    /**
     * The features, in a fixed order: the core, {@code api} and {@code auth} first, in the order of
     * {@code BuiltIn.LANGUAGE}, then the query languages sorted by name, as {@link QueryLanguages#names()} gives
     * them, then the providers of functions sorted by name, as {@link FunctionProviders#providers()} gives them, then
     * the providers of signers sorted by name, then the fetchers sorted by name, then the connectors sorted by name.
     * The order does not hang on the order
     * the providers are found in.
     *
     * @return the features
     */
    public List<Feature> features() {
        return List.copyOf(byName.values());
    }

    /**
     * The language of the features, which a text is read in: the parser reads the built-in features by their
     * grammars, and every other feature by its kind.
     *
     * @return the language
     */
    public Language language() {
        return language;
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
     * The feature of a name in the version dc has, when that version reads a text written for the version asked for:
     * the same major, and the same or an earlier minor ({@link #reads(Feature, FeatureVersion)}). dc's {@code jq 1.2}
     * is the feature for {@code jq 1}, {@code jq 1.0} and {@code jq 1.2}, not for {@code jq 1.3} or {@code jq 2}.
     *
     * @param name  the name of the feature
     * @param asked the version asked for, as a {@code uses} line writes it
     * @return the feature, or empty when dc does not have it in a version that reads the one asked for
     */
    public Optional<Feature> reading(String name, Version asked) {
        return find(name).filter(feature -> feature.version().reads(asked));
    }

    /**
     * Whether dc's version of a feature reads a text written for the version asked for: the rule of conformance, the
     * same major and the same or an earlier minor ({@link Version#reads(Version)}).
     *
     * @param feature the feature as dc has it
     * @param asked   the version a specification asks for
     * @return {@code true} when dc's version reads it
     */
    public static boolean reads(Feature feature, FeatureVersion asked) {
        return feature.version().reads(version(asked));
    }

    /**
     * Why a name a text uses as a feature of a kind is not one it may use, for a message: it is a feature of another
     * kind ({@code sign is a provider of functions, not a query language}); or it is of that kind and the uses line does
     * not name it, with the hint to name it in the version dc has; or dc has no feature of that kind by the name, with
     * those it has.
     *
     * @param name the name, as the text uses it
     * @param kind the kind the text uses it as: a query language, a provider of functions or of signers, or a fetcher
     * @return the reason, a sentence that starts with the name
     */
    public String whyNot(String name, Feature.Kind kind) {
        Feature feature = byName.get(name);
        if (feature != null && feature.kind() != kind) {
            return name + " is " + described(feature.kind()) + ", not " + described(kind);
        }
        if (feature != null) {
            return name + " is " + described(kind) + " the uses of the specification does not name: name it with"
                    + " its version, " + feature.use();
        }
        List<String> has = byName.values().stream().filter(other -> other.kind() == kind).map(Feature::use).toList();
        return name + " is not " + described(kind) + " dc has: it has " + (has.isEmpty() ? "none"
                : String.join(", ", has));
    }

    private static String described(Feature.Kind kind) {
        return switch (kind) {
            case CORE -> "the core";
            case DOMAIN -> "a domain of the language";
            case QUERY_LANGUAGE -> "a query language";
            case FUNCTIONS -> "a provider of functions";
            case SIGNERS -> "a provider of signers";
            case FETCHER -> "a fetcher";
            case CONNECTOR -> "a connector";
        };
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
                language.meaning(), new Feature.Queries(language.gives(), language.readsInput(),
                        language.takesBindings(), language.splits()), codes);
    }

    private static Feature functions(FunctionProviders.Described provider, FunctionProviders functions) {
        String name = provider.name();
        List<FeatureFunction> schema = new ArrayList<>();
        functions.schema(name).forEach((function, provided) -> schema.add(function(function, provided)));
        List<DiagnosticCode> codes = List.of(
                new DiagnosticCode("function.unknown", "A call of a function the provider does not give."),
                new DiagnosticCode("function.arguments", "A call that gives another number of arguments than the"
                        + " function takes."));
        return Feature.functions(name, version(provider.version()), provider.meaning(),
                schema, codes);
    }

    private static Feature signers(SignerProviders.Described provider, SignerProviders signers) {
        String name = provider.name();
        List<FeatureSigner> schema = new ArrayList<>();
        signers.signers(name).forEach((signer, provided) -> schema.add(signer(signer, provided)));
        List<DiagnosticCode> codes = List.of(
                new DiagnosticCode("signer.unknown", "A signed by that names a signer the provider does not give."),
                new DiagnosticCode("signer.arguments", "A signed by that misses an argument of the signer, or gives"
                        + " one it does not take."));
        return Feature.signers(name, version(provider.version()), provider.meaning(), schema,
                codes);
    }

    private static Feature fetcher(FetcherProviders.Described provider) {
        List<DiagnosticCode> codes = List.of(
                new DiagnosticCode("fetch.options", "A fetch with that misses an option the fetcher requires, gives"
                        + " one it does not take or a value of another type, or gives options the fetcher's own"
                        + " check refuses."));
        return Feature.fetcher(provider.name(), version(provider.version()), provider.meaning(),
                provider.options().stream().map(option -> new FeatureOption(option.name(), option.type().written(),
                        option.meaning(), option.required())).toList(), codes);
    }

    private static FeatureSigner signer(String name, ProvidedSigner provided) {
        return new FeatureSigner(name, provided.meaning(), provided.arguments().stream()
                .map(argument -> new FeatureFunction.Argument(argument.name(), argument.type().written(),
                        argument.meaning()))
                .toList(), provided.headers());
    }

    private static FeatureFunction function(String name, ProvidedFunction provided) {
        return new FeatureFunction(name, provided.meaning(), provided.arguments().stream()
                .map(argument -> new FeatureFunction.Argument(argument.name(), argument.type().written(),
                        argument.meaning()))
                .toList(), provided.gives());
    }
}
