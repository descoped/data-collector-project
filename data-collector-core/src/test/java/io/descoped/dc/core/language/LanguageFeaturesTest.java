package io.descoped.dc.core.language;

import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Version;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The features dc has: the core and api, then each query language and each provider of functions, each with its
 * version; a query language and a provider of functions never share a name.
 */
class LanguageFeaturesTest {

    private static FunctionProvider provider(String name) {
        return provider(name, new FeatureVersion(2, 1));
    }

    private static FunctionProvider provider(String name, FeatureVersion version) {
        return new FunctionProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public FeatureVersion version() {
                return version;
            }

            @Override
            public String meaning() {
                return "Functions of the test.";
            }

            @Override
            public Map<String, ProvidedFunction> functions() {
                return Map.of("f", new ProvidedFunction("A function.", List.of(new ProvidedFunction.Argument("a",
                        ArgumentType.TEXT, "a text")), "text", arguments -> "x"));
            }
        };
    }

    @Test
    void theFeaturesAreTheCoreApiTheQueryLanguagesAndTheProviders() {
        LanguageFeatures features = LanguageFeatures.of(QueryLanguages.installed(),
                FunctionProviders.of(List.of(provider("sign"))));
        assertEquals(List.of("core 1", "api 1", "crawl 1", "journey 1", "auth 1", "css 1", "jq 1", "regex 1", "xpath 1", "sign 2.1"),
                features.features().stream().map(Feature::use).toList());
        Feature sign = features.find("sign").orElseThrow();
        assertEquals(Feature.Kind.FUNCTIONS, sign.kind());
        assertEquals("f", sign.functions().getFirst().name());
        assertEquals(1, sign.functions().getFirst().arguments().size());
        assertEquals(Feature.Kind.QUERY_LANGUAGE, features.find("jq").orElseThrow().kind());
        assertTrue(features.find("jsonpath").isEmpty());
        // one language of them all, which a text is read in
        assertEquals(features.features(), features.language().features());
        assertEquals("sign", features.language().ownerOf("sign").name());
    }

    // the feature for a version asked for is the one dc has when it reads that version, by the rule of conformance:
    // the same major and the same or an earlier minor
    @Test
    void theFeatureForAVersionIsTheOneDcHasWhenItReadsThatVersion() {
        LanguageFeatures features = LanguageFeatures.of(QueryLanguages.installed(),
                FunctionProviders.of(List.of(provider("sign", new FeatureVersion(1, 2)))));
        for (String asked : List.of("1", "1.0", "1.1", "1.2")) {
            assertEquals("sign 1.2", features.reading("sign", Version.parse(asked)).orElseThrow().use(), asked);
            assertTrue(LanguageFeatures.reads(features.find("sign").orElseThrow(), new FeatureVersion(
                    Version.parse(asked).major(), Version.parse(asked).minor())), asked);
        }
        for (String asked : List.of("1.3", "2", "2.0")) {
            assertTrue(features.reading("sign", Version.parse(asked)).isEmpty(), asked);
            assertFalse(LanguageFeatures.reads(features.find("sign").orElseThrow(), new FeatureVersion(
                    Version.parse(asked).major(), Version.parse(asked).minor())), asked);
        }
        assertTrue(features.reading("stamp", Version.of(1)).isEmpty());
        assertEquals("api 1", features.reading("api", Version.parse("1.0")).orElseThrow().use());
    }

    @Test
    void aQueryLanguageAndAProviderOfOneNameAreRefused() {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders providers = FunctionProviders.of(List.of(provider("jq")));
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> LanguageFeatures.of(languages, providers));
        assertEquals("A query language and a function provider give the name 'jq': a feature has one name",
                refused.getMessage());
    }

    // what the server's start does with a plug-in's fetcher named http, dc's own: the kit's checks refuse it too
    @Test
    void aFetcherNamedHttpIsRefused() {
        FetcherProvider http = new FetcherProvider() {
            @Override
            public String name() {
                return "http";
            }

            @Override
            public FeatureVersion version() {
                return new FeatureVersion(1, 0);
            }

            @Override
            public String meaning() {
                return "A made-up fetcher.";
            }

            @Override
            public List<FetcherOption> options() {
                return List.of();
            }

            @Override
            public Fetcher open(FetcherContext context) {
                throw new UnsupportedOperationException();
            }
        };
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> LanguageFeatures.check(List.of(), List.of(), List.of(), List.of(http), List.of()));
        assertTrue(refused.getMessage().contains("dc's own fetcher"), refused.getMessage());
    }
}
