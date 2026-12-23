package io.descoped.dc.dsl.model;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.FeatureOption;
import io.descoped.dc.dsl.language.FeatureSigner;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.model.connector.ConnectorTables;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The feature of the language that a provider of the plug-in API gives: a query language, a provider of functions or
 * of signers, a fetcher or a connector, as its tables, which the language's documents are written from
 * ({@code FeatureDocument}, {@code FeatureTables}, {@code TextMateGrammar} of data-collector-dsl). dc's engine makes the
 * features of the providers it installs with these, once it has checked them; a plug-in's tests write its documents
 * with them. Nothing here checks a provider: what it gives is taken as it is.
 */
public final class ProvidedFeatures {

    private ProvidedFeatures() {
    }

    /**
     * The feature of a query language.
     *
     * @param language the query language
     * @return the feature
     */
    public static Feature of(QueryLanguage language) {
        List<DiagnosticCode> codes = new ArrayList<>();
        codes.add(new DiagnosticCode("query.syntax", "A query the language cannot parse."));
        codes.add(new DiagnosticCode("query.not-a-split", "A split of items or each that returns a single value."));
        if (language.readsInput()) {
            codes.add(new DiagnosticCode("lower.input-missing", "A query that reads the output of a preceding query in "
                    + "a pipeline and has none."));
        } else {
            codes.add(new DiagnosticCode("query.template", "A ${ in the source of a query: a query is never a "
                    + "template."));
            codes.add(new DiagnosticCode("lower.input-not-taken", "A query after another in a pipeline, in a language "
                    + "that reads only the current document."));
        }
        if (language.takesBindings()) {
            codes.add(new DiagnosticCode("query.binding-name", "A binding whose name the query cannot reference as "
                    + "$name."));
            codes.add(new DiagnosticCode("query.binding-out-of-scope", "A binding on the split of an each, or on a"
                    + " query under it."));
            codes.add(new DiagnosticCode("model.duplicate-binding", "Two bindings of a query with the same name."));
        } else {
            codes.add(new DiagnosticCode("lower.bindings-not-taken", "A binding on a query of a language that does not "
                    + "support bindings."));
        }
        return Feature.queryLanguage(language.name(), version(language.version()), language.title(),
                language.meaning(), new Feature.Queries(language.gives(), language.readsInput(),
                        language.takesBindings(), language.splits()), codes);
    }

    /**
     * The feature of a provider of functions.
     *
     * @param provider the provider
     * @return the feature
     */
    public static Feature of(FunctionProvider provider) {
        return functions(provider.name(), provider.version(), provider.meaning(), provider.functions());
    }

    /**
     * The feature of a provider of functions, as it was read.
     *
     * @param name      its name
     * @param version   its version
     * @param meaning   what its functions are for
     * @param functions its functions by their names, in its order
     * @return the feature
     */
    public static Feature functions(String name, FeatureVersion version, String meaning,
                                    Map<String, ProvidedFunction> functions) {
        List<FeatureFunction> schema = new ArrayList<>();
        functions.forEach((function, provided) -> schema.add(function(function, provided)));
        List<DiagnosticCode> codes = List.of(
                new DiagnosticCode("function.unknown", "A call of a function the provider does not declare."),
                new DiagnosticCode("function.arguments", "A call with a number of arguments other than the function "
                        + "takes."));
        return Feature.functions(name, version(version), meaning, schema, codes);
    }

    /**
     * The feature of a provider of signers.
     *
     * @param provider the provider
     * @return the feature
     */
    public static Feature of(SignerProvider provider) {
        return signers(provider.name(), provider.version(), provider.meaning(), provider.signers());
    }

    /**
     * The feature of a provider of signers, as it was read.
     *
     * @param name    its name
     * @param version its version
     * @param meaning what its signers are for
     * @param signers its signers by their names, in its order
     * @return the feature
     */
    public static Feature signers(String name, FeatureVersion version, String meaning,
                                  Map<String, ProvidedSigner> signers) {
        List<FeatureSigner> schema = new ArrayList<>();
        signers.forEach((signer, provided) -> schema.add(signer(signer, provided)));
        List<DiagnosticCode> codes = List.of(
                new DiagnosticCode("signer.unknown", "A signed by that names a signer the provider does not declare."),
                new DiagnosticCode("signer.arguments", "A signed by that omits an argument of the signer, or passes "
                        + "one the signer does not accept."));
        return Feature.signers(name, version(version), meaning, schema, codes);
    }

    /**
     * The feature of a fetcher.
     *
     * @param provider the provider of the fetcher
     * @return the feature
     */
    public static Feature of(FetcherProvider provider) {
        return fetcher(provider.name(), provider.version(), provider.meaning(), provider.options());
    }

    /**
     * The feature of a fetcher, as its provider was read.
     *
     * @param name    its name
     * @param version its version
     * @param meaning what the fetcher is for
     * @param options the options a fetch with it takes
     * @return the feature
     * @throws IllegalStateException if the name is {@code http}, dc's own fetcher, which no provider may take
     */
    public static Feature fetcher(String name, FeatureVersion version, String meaning, List<FetcherOption> options) {
        if (ApiFeature.HTTP.equals(name)) {
            throw new IllegalStateException("A fetcher provider's name is " + name + ", dc's own fetcher, which no"
                    + " provider may take");
        }
        List<DiagnosticCode> codes = List.of(
                new DiagnosticCode("fetch.options", "A fetch with that omits an option the fetcher requires, passes "
                        + "one it does not accept or a value of the wrong type, or passes options the fetcher's own "
                        + "validation refuses."));
        return Feature.fetcher(name, version(version), meaning, options.stream()
                .map(option -> new FeatureOption(option.name(), option.type().written(), option.meaning(),
                        option.required()))
                .toList(), codes);
    }

    /**
     * The feature of a connector.
     *
     * @param provider the provider of the connector
     * @return the feature
     */
    public static Feature of(ConnectorProvider provider) {
        return connector(provider.name(), provider.version(), provider.title(), provider.meaning(),
                provider.grammar());
    }

    /**
     * The feature of a connector, as its provider was read.
     *
     * @param name    its name
     * @param version its version
     * @param title   its title
     * @param meaning what it reads
     * @param grammar its words
     * @return the feature
     */
    public static Feature connector(String name, FeatureVersion version, String title, String meaning,
                                    FeatureGrammar grammar) {
        return ConnectorTables.feature(name, version, title, meaning, grammar);
    }

    private static Version version(FeatureVersion version) {
        return new Version(version.major(), version.minor());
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
