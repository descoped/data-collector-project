package io.descoped.dc.core.compile;

import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.fetch.FetchCodes;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.journey.JourneyCodes;
import io.descoped.dc.core.language.TestFeatures;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.value.FunctionCodes;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.SpecCodes;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A provider's compile that fails with anything but a {@code QuerySyntaxException} is a {@code query.syntax} error at
 * the query's place, never an exception out of the check, and its message names the failure's class only, never what
 * the provider's message says. A call of a function no provider gives is a {@code function.unknown} error at the
 * value's place.
 */
class TextTableTest {

    // a language whose compile fails as a provider with a defect would
    static final class Failing implements QueryLanguage {

        @Override
        public String name() {
            return "failing";
        }

        @Override
        public String title() {
            return "failing query";
        }

        @Override
        public FeatureVersion version() {
            return FeatureVersion.of(1);
        }

        @Override
        public String meaning() {
            return "A language of the tests.";
        }

        @Override
        public String gives() {
            return "Nothing a run reads.";
        }

        @Override
        public boolean readsInput() {
            return false;
        }

        @Override
        public boolean takesBindings() {
            return false;
        }

        @Override
        public boolean splits() {
            return false;
        }

        @Override
        public CompiledQuery compile(String text) {
            throw new IllegalStateException("a message that may hold anything: secret");
        }

        @Override
        public boolean isItem(Object document) {
            return false;
        }

        @Override
        public Object parse(byte[] bytes) {
            return bytes;
        }

        @Override
        public byte[] serialize(Object item) {
            return (byte[]) item;
        }

        @Override
        public String contentType() {
            return "application/octet-stream";
        }
    }

    @Test
    void thatACompileThatFailsIsASyntaxErrorAtTheQuery() {
        Failing failing = new Failing();
        QueryLanguages languages = QueryLanguages.of(List.of(failing));
        FunctionProviders functions = FunctionProviders.of(List.of());
        TextTable table = new TextTable(languages, functions, SignerProviders.of(List.of()), FetcherProviders.of(List.of()),
                Set.of("api", "failing"),
                TestFeatures.of(languages, functions));
        StepAddress at = StepAddress.of("start").step("steps", 0).part("split");

        table.query(at, failing, "a b");
        table.split(at, new LanguageQuery("failing", "a b", null, Map.of()));

        List<Diagnostic> diagnostics = table.diagnostics();
        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.syntax", diagnostic.code());
        assertEquals(at, diagnostic.address());
        assertEquals("text", diagnostic.field());
        assertNull(diagnostic.range());
        assertEquals("The failing query \"a b\" does not compile: the language failed with"
                + " java.lang.IllegalStateException", diagnostic.message());
        assertFalse(diagnostic.message().contains("secret"));
        assertTrue(table.queries().texts("failing").isEmpty());
    }

    // a provider of one function, hmac
    static FunctionProvider sign() {
        return sign(FeatureVersion.of(1));
    }

    // a provider of one function, hmac, at the version
    static FunctionProvider sign(FeatureVersion version) {
        return new FunctionProvider() {
            @Override
            public String name() {
                return "sign";
            }

            @Override
            public FeatureVersion version() {
                return version;
            }

            @Override
            public String meaning() {
                return "Signs.";
            }

            @Override
            public Map<String, ProvidedFunction> functions() {
                return Map.of("hmac", new ProvidedFunction("A signature.", List.of(new ProvidedFunction.Argument(
                        "text", ArgumentType.TEXT, "what is signed")), "text", arguments -> "x"));
            }
        };
    }

    @Test
    void thatACallOfAProviderOrAFunctionDcDoesNotHaveIsAnErrorAtTheValue() {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.of(List.of(sign()));
        TextTable table = new TextTable(languages, functions, SignerProviders.of(List.of()), FetcherProviders.of(List.of()),
                Set.of("api", "sign",
                "jq"),
                TestFeatures.of(languages, functions));
        StepAddress at = StepAddress.of("start");

        table.value(at, "url", new Template("/items?sig=${sign.hmac(page)}"));
        table.value(at, "url", new FunctionCall("sign", "md5", List.of(new Reference("page"))));
        table.value(at.part("headers").key("X-Sig").index(0), null, new Template("${hash.sha(page)}"));
        table.value(at, "url", new FunctionCall("sign", "hmac", List.of()));
        table.value(at, "url", new FunctionCall("jq", "f", List.of()));

        List<Diagnostic> diagnostics = table.diagnostics();
        assertEquals(List.of(FunctionCodes.UNKNOWN, SpecCodes.NOT_IN_USES, FunctionCodes.ARGUMENTS,
                SpecCodes.NOT_IN_USES), diagnostics.stream().map(Diagnostic::code).toList(), diagnostics::toString);
        assertEquals("The call sign.hmac gives 0 arguments; the function takes 1", diagnostics.get(2).message());
        assertEquals("The call jq.f: jq is a query language, not a provider of functions",
                diagnostics.get(3).message());
        assertEquals(at, diagnostics.getFirst().address());
        assertEquals("url", diagnostics.getFirst().field());
        assertNull(diagnostics.getFirst().range(), "a call that is the whole value is found at its field");
        assertEquals("The call sign.md5 names a function the provider sign does not give: it has hmac",
                diagnostics.getFirst().message());
        assertEquals(at.part("headers").key("X-Sig").index(0), diagnostics.get(1).address());
        assertNull(diagnostics.get(1).field());
        assertEquals(new Diagnostic.Range(0, 17), diagnostics.get(1).range(), "a call in a text is found at its ${...}");
        assertEquals("The call hash.sha: hash is not a provider of functions dc has: it has sign 1",
                diagnostics.get(1).message());
    }

    @Test
    void thatTheHintToNameAProviderGivesTheVersionDcHas() {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.of(List.of(sign(new FeatureVersion(1, 2))));
        TextTable table = new TextTable(languages, functions, SignerProviders.of(List.of()), FetcherProviders.of(List.of()),
                Set.of("api"),
                TestFeatures.of(languages, functions));

        table.value(StepAddress.of("start"), "url", new FunctionCall("sign", "hmac", List.of(new Reference("page"))));

        List<Diagnostic> diagnostics = table.diagnostics();
        assertEquals(List.of(SpecCodes.NOT_IN_USES), diagnostics.stream().map(Diagnostic::code).toList());
        assertEquals("The call sign.hmac: sign is a provider of functions the uses of the specification does not"
                + " name: name it with its version, sign 1.2", diagnostics.getFirst().message());
    }

    // a journey through a fetcher without sessions is refused; one with sessions passes; http is never named
    @Test
    void theFetcherOfAJourneyOffersSessions() {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.of(List.of());
        TextTable table = new TextTable(languages, functions, SignerProviders.of(List.of()),
                FetcherProviders.of(List.of(new Provider("plain", false), new Provider("sessions", true))),
                Set.of("api", "journey", "plain", "sessions"), TestFeatures.of(languages, functions));
        StepAddress at = StepAddress.of("login");
        table.session(at, new Fetch("sessions", Map.of()), false);
        assertEquals(List.of(), table.diagnostics());
        table.session(at, new Fetch("plain", Map.of()), false);
        table.session(at, new Fetch("http", Map.of()), false);
        table.session(at, new Fetch("other", Map.of()), false);
        assertEquals(List.of(JourneyCodes.NO_SESSIONS + " login fetch", FetchCodes.UNKNOWN + " login fetch",
                        SpecCodes.NOT_IN_USES + " login fetch"),
                table.diagnostics().stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " "
                        + diagnostic.field()).toList());
    }

    private record Provider(String name, boolean sessions) implements FetcherProvider {

        @Override
        public FeatureVersion version() {
            return FeatureVersion.of(1);
        }

        @Override
        public String meaning() {
            return "A fetcher of the test.";
        }

        @Override
        public List<FetcherOption> options() {
            return List.of();
        }

        @Override
        public Fetcher open(FetcherContext context) {
            return new Fetcher() {
                @Override
                public Fetched fetch(FetchRequest request) throws IOException {
                    throw new IOException("the test fetches nothing");
                }
            };
        }
    }
}
