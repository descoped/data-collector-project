package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Small models built in the tests of the printer: a specification of a few functions, which starts at the first, and
 * a request with only its steps.
 */
final class Models {

    static final Template URL = new Template("https://example.org");

    private Models() {
    }

    /** A specification of the functions, with the topic "t" and nothing else, which starts at the first function. */
    static Specification specification(Function... functions) {
        return specification(List.of(), functions);
    }

    /** A specification of the identities and the functions, which starts at the first function. */
    static Specification specification(List<JwtIdentity> identities, Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return new Specification("S", "s", new java.util.TreeMap<>(Map.of("api", FeatureVersion.of(1), "jq", FeatureVersion.of(1), "xpath", FeatureVersion.of(1), "regex", FeatureVersion.of(1))), new Template("t"), Map.of(), null, identities, List.of(), byId,
                functions[0].id());
    }

    /** A get request of the URL https://example.org with its steps. */
    static Request get(String id, Step... steps) {
        return new Request(id, List.of(), Method.GET, URL, null, null, null, Map.of(), null, null, List.of(), List.of(steps));
    }

    /** A get request with one header. */
    static Request get(String id, String header, Value value) {
        return new Request(id, List.of(), Method.GET, URL, null, null, null, Map.of(header, List.of(value)), null, null,
                List.of(), List.of());
    }

    static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }
}
