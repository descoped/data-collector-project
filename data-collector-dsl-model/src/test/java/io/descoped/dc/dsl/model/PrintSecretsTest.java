package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.plan.Diagnostic;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A message never shows the text of a template, a setting, a call or a query: a model can hold a secret in one, and
 * diagnostics are sent back to callers and may be logged. Every text of the model below holds the marker; each but
 * the plain texts, which a string always holds, cannot be written, with a line break in the name of a setting, in a
 * text argument of a call or in a query, and gives a diagnostic. No message and no diagnostic's text holds any part of
 * the marker.
 */
class PrintSecretsTest {

    private static final String SECRET = "s3cr3t";
    private static final String F = "f";
    private static final String BROKEN = SECRET + "\nline";
    private static final String BROKEN_TEMPLATE = SECRET + "\n${f.g('" + SECRET + "\nb')}";
    private static final String PLAIN = SECRET + "\n\tplain";
    // the texts of the model below that cannot be written
    private static final int SECRETS = 27;

    @Test
    void noMessageShowsTheTextOfATemplateASettingACallOrAQuery() {
        List<Diagnostic> diagnostics = SpecificationPrinter.print(model()).diagnostics();
        Set<String> codes = new TreeSet<>();
        for (Diagnostic diagnostic : diagnostics) {
            codes.add(diagnostic.code());
            assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
            assertFalse(diagnostic.toString().contains(SECRET), diagnostic.toString());
        }
        assertEquals(Set.of(PrintCodes.LINE_BREAK), codes);
        assertEquals(SECRETS, diagnostics.size(), () -> Printed.diagnostics(diagnostics));
    }

    private static Specification model() {
        Map<String, Function> functions = new LinkedHashMap<>();
        functions.put(F, request());
        functions.put("loop", new Feed("loop", List.of(), new Template("${c}"), null, null, null, Map.of(), null, List.of(),
                Start.get("c", new Template(BROKEN_TEMPLATE), jq(BROKEN)), List.of(new Call(F, Map.of("a", jq(BROKEN)))), new Next("c", jq(BROKEN)),
                new Stop(jq(BROKEN), Comparison.EQUAL, jq(BROKEN)), List.of(), null));
        functions.put("upload", new Request("upload", List.of(), Method.POST, new Template(BROKEN_TEMPLATE), null,
                null, null, Map.of(),
                new Multipart(List.of(new Part("p", new Template(BROKEN_TEMPLATE), new Setting(BROKEN),
                        PLAIN))), null, List.of(new Accept(List.of(new StatusRange(200, 200)),
                new AcceptWhen(jq(BROKEN), List.of(PLAIN)))), List.of()));
        return new Specification("S", PLAIN, new java.util.TreeMap<>(Map.of("api", FeatureVersion.of(1), "auth", FeatureVersion.of(1), "jq", FeatureVersion.of(1), "regex", FeatureVersion.of(1), "sign", FeatureVersion.of(1))), new Template(PLAIN), Map.of("v", new Template(BROKEN_TEMPLATE)), Source.unlimited(new Template("https://example.org"), Map.of("h", List.of(new Template(BROKEN_TEMPLATE),
                new FunctionCall("sign", "hmac", List.of(new Template(BROKEN))))), PLAIN),
                List.of(new OAuthLogin("grant", new Setting(BROKEN), new Template(BROKEN_TEMPLATE), new ClientProof(ClientProof.Kind.CERTIFICATE, PLAIN),
                        OAuthGrant.JWT_BEARER, null, null, null, new Setting(BROKEN), null, List.of(new Template(BROKEN_TEMPLATE)),
                        Map.<String, Value>of("c", new Template(BROKEN_TEMPLATE)), Audience.ISSUER, null, null, List.of())), functions, F);
    }

    private static Request request() {
        Items items = new Items(jq(BROKEN), jq(BROKEN),
                Map.of("x", jq(BROKEN)), List.of(
                new StoreStep(new Template(BROKEN_TEMPLATE), Map.of("e", new Template(BROKEN_TEMPLATE))),
                new Call("g", Map.of("a", new LanguageQuery("regex", BROKEN, jq(BROKEN), Map.of()))),
                new ProcessStep(PLAIN, List.of())));
        return new Request(F, List.of(), Method.POST, new Template(BROKEN_TEMPLATE), null, null, null, Map.of(),
                new Form(new Setting(BROKEN)), null, List.of(), List.of(items));
    }

    private static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }
}
