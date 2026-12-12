package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

// small models built by hand for the checks, and the assertion of one finding
final class CheckModels {

    static final String STEPS = "steps";
    static final String NEXT = "next";
    static final String FROM = "from";

    private CheckModels() {
    }

    static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }

    static Items items(Query split, Step... steps) {
        return new Items(split, jq(".id"), Map.of(), List.of(steps));
    }

    static Items items(Step... steps) {
        return items(jq(".items[]"), steps);
    }

    static Each each(Step... steps) {
        return new Each(jq(".parts[]"), List.of(steps));
    }

    static StoreStep store() {
        return new StoreStep(new Template("entry"), Map.of());
    }

    static Call call(String target) {
        return new Call(target, Map.of());
    }

    static Request get(String id, Step... steps) {
        return request(id, Map.of(), null, steps);
    }

    static Request get(String id, List<String> parameters, Step... steps) {
        return new Request(id, parameters, Method.GET, new Template("https://example.test/" + id), null, null, null,
                Map.of(), null,
                null, List.of(), List.of(steps));
    }

    static Request request(String id, Map<String, List<Value>> headers, RequestBody body, Step... steps) {
        return new Request(id, List.of(), Method.GET, new Template("https://example.test/" + id), null, null, null, headers,
                body, null, List.of(),
                List.of(steps));
    }

    // a feed whose paging value is from
    static Feed feed(String id, Step... steps) {
        return new Feed(id, List.of(), new Template("https://example.test/" + id + "?from=${from}"), null, null, null,
                Map.of(), null, List.of(),
                Start.of(FROM, new Literal(0L)), List.of(steps), new Next(FROM, jq(".next")), null, List.of(), null);
    }

    static Specification specification(String start, Function... functions) {
        return specification(Map.of(), List.of(), start, functions);
    }

    static Specification specification(Function... functions) {
        return specification(functions[0].id(), functions);
    }

    static Specification specification(Map<String, List<Value>> headers, List<Login> logins, String start,
                                       Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return new Specification("test", "test", Map.of(), new Template("topic"), Map.of(), Source.unlimited(new Template("https://example.org"), headers, null), logins, byId, start);
    }

    static Specification specification(Map<String, Value> parameters, Source source, Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return new Specification("test", "test", Map.of(), new Template("topic"), parameters, source, List.of(), byId,
                functions[0].id());
    }

    // the address of a step in a function by its index path
    static StepAddress step(String function, int... path) {
        StepAddress address = StepAddress.of(function);
        for (int index : path) {
            address = address.step(STEPS, index);
        }
        return address;
    }

    // the one diagnostic of the checks on a model
    static Diagnostic only(Specification model) {
        List<Diagnostic> diagnostics = ModelChecks.check(model);
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        return diagnostics.getFirst();
    }

    static void assertFinding(String code, Diagnostic.Severity severity, StepAddress address, String field,
                              Diagnostic diagnostic) {
        assertEquals(List.of(code, severity, String.valueOf(address), String.valueOf(field)),
                List.of(diagnostic.code(), diagnostic.severity(), String.valueOf(diagnostic.address()),
                        String.valueOf(diagnostic.field())), diagnostic.toString());
        assertEquals(address, diagnostic.address());
    }

    static void assertError(String code, StepAddress address, String field, Diagnostic diagnostic) {
        assertFinding(code, Diagnostic.Severity.ERROR, address, field, diagnostic);
    }
}
