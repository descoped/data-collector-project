package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.language.TestFeatures;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.SpecCodes;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One test per limit of dc ({@link LimitCodes}): a small model built by hand, and the code, the address and the field
 * of what the check of the specification reports. A message never holds the text of a template, an expression or a
 * query.
 */
class ModelLimitsTest {

    private static final String SECRET = "secret-text";
    static final String PAGE = "page";
    private static final String STEPS = "steps";
    private static final String INPUT = "input";
    private static final String KEY = "key";
    private static final String BODY = "body";
    private static final String ID = ".id";
    private static final StepAddress FIRST_STEP = StepAddress.of(PAGE).step(STEPS, 0);

    static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }

    static Items items(Query key, Step... steps) {
        return new Items(jq(".items[]"), key, Map.of(), List.of(steps));
    }

    static Items items(Step... steps) {
        return items(jq(ID), steps);
    }

    static StoreStep store() {
        return new StoreStep(new Template("entry"), Map.of());
    }

    static Request request(String id, Method method, RequestBody body, Retry retry, List<Accept> accept,
                           Step... steps) {
        return new Request(id, List.of(), method, new Template("https://example.test/" + SECRET), null, null, null, Map.of(),
                body, retry, accept,
                List.of(steps));
    }

    static Request get(Step... steps) {
        return request(PAGE, Method.GET, null, null, List.of(), steps);
    }

    static Specification specification(Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return new Specification("test", "test", new TreeMap<>(Map.of("api", FeatureVersion.of(1), "auth",
                FeatureVersion.of(1), "jq", FeatureVersion.of(1), "xpath", FeatureVersion.of(1), "regex",
                FeatureVersion.of(1))), new Template("topic"), Map.of(), null, List.of(), byId, functions[0].id());
    }

    // the one diagnostic the check of the model gives
    static Diagnostic only(Specification model) {
        SpecificationCheck check = SpecificationCheck.of(model);
        assertTrue(check.hasErrors());
        assertEquals(1, check.diagnostics().size(), check.diagnostics().toString());
        Diagnostic diagnostic = check.diagnostics().getFirst();
        assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
        return diagnostic;
    }

    static void assertDiagnostic(String code, StepAddress address, String field, Diagnostic diagnostic) {
        assertEquals(code, diagnostic.code());
        assertEquals(address, diagnostic.address());
        assertEquals(field, diagnostic.field());
        assertTrue(diagnostic.isError());
    }

    @Test
    void aQueryLanguageTheUsesDoesNotName() {
        LanguageQuery key = new LanguageQuery("jsonpath", SECRET, null, Map.of());
        Diagnostic diagnostic = only(specification(get(items(key, store()))));
        assertDiagnostic(SpecCodes.NOT_IN_USES, FIRST_STEP.part(KEY), "language", diagnostic);
        assertEquals("A query in jsonpath: jsonpath is not a query language dc has: it has css 1, jq 1, regex 1,"
                + " xpath 1", diagnostic.message());

        Specification model = specification(get(items(jq(ID), store())));
        Map<String, FeatureVersion> uses = new TreeMap<>(model.uses());
        uses.remove("jq");
        // the split and the key are both in jq
        List<Diagnostic> unnamed = SpecificationCheck.of(uses(model, uses)).diagnostics();
        assertEquals(List.of(FIRST_STEP.part("split"), FIRST_STEP.part(KEY)),
                unnamed.stream().map(Diagnostic::address).toList(), unnamed::toString);
        for (Diagnostic each : unnamed) {
            assertEquals(SpecCodes.NOT_IN_USES, each.code());
            assertEquals("A query in jq: jq is a query language the uses of the specification does not name: name"
                    + " it with its version, jq 1", each.message());
        }
    }

    @Test
    void aProviderOfFunctionsUsedAsAQueryLanguage() {
        Specification model = specification(get(items(new LanguageQuery("sign", SECRET, null, Map.of()), store())));
        Map<String, FeatureVersion> uses = new TreeMap<>(model.uses());
        uses.put("sign", FeatureVersion.of(1));
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.of(List.of(TextTableTest.sign()));

        List<Diagnostic> diagnostics = ModelLimits.check(uses(model, uses), languages,
                TestFeatures.of(languages, functions));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertDiagnostic(SpecCodes.NOT_IN_USES, FIRST_STEP.part(KEY), "language", diagnostics.getFirst());
        assertEquals("A query in sign: sign is a provider of functions, not a query language",
                diagnostics.getFirst().message());
    }

    // the model with other features on its uses line
    static Specification uses(Specification model, Map<String, FeatureVersion> uses) {
        return new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(), model.source(),
                model.logins(), model.functions(), model.start());
    }

    @Test
    void aJqQueryWithAnInput() {
        LanguageQuery key = new LanguageQuery("jq", SECRET, jq(".item"), Map.of());
        assertDiagnostic(LimitCodes.INPUT_NOT_TAKEN, FIRST_STEP.part(KEY), INPUT,
                only(specification(get(items(key, store())))));
    }

    @Test
    void aRegularExpressionWithoutAnInput() {
        LanguageQuery key = new LanguageQuery("regex", SECRET, null, Map.of());
        assertDiagnostic(LimitCodes.INPUT_MISSING, FIRST_STEP.part(KEY), INPUT,
                only(specification(get(items(key, store())))));
    }

    @Test
    void aRegularExpressionWithBindings() {
        LanguageQuery key = new LanguageQuery("regex", SECRET, jq(ID), Map.of("name", "variable"));
        assertDiagnostic(LimitCodes.BINDINGS_NOT_TAKEN, FIRST_STEP.part(KEY), "bindings",
                only(specification(get(items(key, store())))));
    }

    @Test
    void aBodyOnARequestThatSendsNone() {
        Request delete = request("remove", Method.DELETE, new Text(new Template(SECRET)), null, List.of());
        assertDiagnostic(LimitCodes.BODY_NOT_SENT, StepAddress.of("remove"), BODY, only(specification(delete)));
    }

    @Test
    void aRetryOnARequestThatIsNotAGet() {
        Request post = request("send", Method.POST, null, new Retry(404, Duration.ofSeconds(15)), List.of());
        assertDiagnostic(LimitCodes.RETRY_NOT_TAKEN, StepAddress.of("send"), "retry", only(specification(post)));
    }

    // any status code from 100 to 599 is one dc takes, 429 and a code without a name among them
    @Test
    void anAcceptOfAnyStatusCode() {
        Accept accept = new Accept(List.of(new StatusRange(100, 199), new StatusRange(429, 429),
                new StatusRange(599, 599)), null);
        Request get = request(PAGE, Method.GET, null, null, List.of(accept));
        assertEquals(List.of(), SpecificationCheck.of(specification(get)).diagnostics());
    }

    @Test
    void aPartWithACharsetTheJdkDoesNotHave() {
        Multipart body = new Multipart(List.of(new Part("file", null, new Template(SECRET), "no-such-charset")));
        Request post = request("upload", Method.POST, body, null, List.of());
        assertDiagnostic(LimitCodes.UNKNOWN_CHARSET, StepAddress.of("upload").part(BODY).part("parts").index(0),
                "charset", only(specification(post)));
    }

    @Test
    void aRetryEveryLongerThanAWholeNumberOfOneUnitHolds() {
        Retry retry = new Retry(404, Duration.ofHours(Integer.MAX_VALUE + 1L));
        Request get = request(PAGE, Method.GET, null, retry, List.of());
        assertDiagnostic(LimitCodes.OUT_OF_RANGE, StepAddress.of(PAGE).part("retry"), "every",
                only(specification(get)));
    }

    // a request of a login has the limits of a request function: here a get with a body, and a jq query with input
    @Test
    void aRequestOfALoginHasTheLimitsOfARequestFunction() {
        Template url = new Template("https://source.test/token");
        LanguageQuery withInput = new LanguageQuery("jq", ".token", jq(".data"), Map.of());
        Login login = new RequestLogin("api", List.of(new LoginRequest(Method.GET, url, null, Map.of(),
                null, new Text(new Template(SECRET)), null, List.of(), List.of(new Next("token", withInput)),
                        null)),
                Map.of("Authorization", List.of(new Template("Bearer ${token}"))), List.of());
        Request page = new Request(PAGE, List.of(), Method.GET, url, "api", null, null, Map.of(), null, null, List.of(),
                List.of());
        Specification model = specification(page);
        Specification withLogin = new Specification(model.id(), model.name(), model.uses(), model.topic(), Map.of(),
                Source.unlimited(new Template("https://source.test"), Map.of(), null), List.of(login),
                model.functions(), PAGE);

        List<Diagnostic> diagnostics = SpecificationCheck.of(withLogin).diagnostics();

        StepAddress request = StepAddress.login("api").part("requests").index(0);
        assertEquals(2, diagnostics.size(), diagnostics::toString);
        assertDiagnostic(LimitCodes.INPUT_NOT_TAKEN, request.part("next").index(0).part("query"), INPUT,
                diagnostics.get(0));
        assertDiagnostic(LimitCodes.BODY_NOT_SENT, request, BODY, diagnostics.get(1));
    }
}
