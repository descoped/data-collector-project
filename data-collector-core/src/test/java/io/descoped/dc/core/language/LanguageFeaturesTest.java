package io.descoped.dc.core.language;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.Feature;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The features dc has: the core and api, then each query language and each provider of functions, each with its
 * version; a query language and a provider of functions never share a name.
 */
class LanguageFeaturesTest {

    private static FunctionProvider provider(String name) {
        return new FunctionProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public FeatureVersion version() {
                return new FeatureVersion(2, 1);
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
        assertEquals(List.of("core 1", "api 1", "css 1", "jq 1", "regex 1", "xpath 1", "sign 2.1"),
                features.features().stream().map(Feature::use).toList());
        Feature sign = features.find("sign").orElseThrow();
        assertEquals(Feature.Kind.FUNCTIONS, sign.kind());
        assertEquals("f", sign.functions().getFirst().name());
        assertEquals(1, sign.functions().getFirst().arguments().size());
        assertEquals(Feature.Kind.QUERY_LANGUAGE, features.find("jq").orElseThrow().kind());
        assertTrue(features.find("jsonpath").isEmpty());
    }

    @Test
    void aQueryLanguageAndAProviderOfOneNameAreRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> LanguageFeatures.of(QueryLanguages.installed(), FunctionProviders.of(List.of(provider("jq")))));
        assertEquals("A query language and a function provider give the name 'jq': a feature has one name",
                refused.getMessage());
    }
}
