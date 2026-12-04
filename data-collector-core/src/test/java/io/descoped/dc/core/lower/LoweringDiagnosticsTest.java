package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Cursor;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One test per diagnostic of the lowering: a small model built by hand, and the code, the address and the field of
 * what it reports. A message never holds the text of a template, an expression or a query.
 */
class LoweringDiagnosticsTest {

    private static final String SECRET = "secret-text";
    static final String PAGE = "page";
    private static final String STEPS = "steps";
    private static final String INPUT = "input";
    private static final String KEY = "key";
    private static final String BODY = "body";
    private static final String NEXT = "next";
    private static final String DOCUMENT = "document";
    private static final String ID = ".id";
    private static final StepAddress FIRST_STEP = StepAddress.of(PAGE).step(STEPS, 0);
    private static final StepAddress FIRST_ITEM_STEP = FIRST_STEP.step(STEPS, 0);

    static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }

    static Items items(Query key, Step... steps) {
        return new Items(jq(".items[]"), key, Map.of(), List.of(steps));
    }

    static Items items(Step... steps) {
        return items(jq(ID), steps);
    }

    static Store store() {
        return new Store(new Template("entry"), Map.of());
    }

    static Request request(String id, Method method, RequestBody body, Retry retry, List<Accept> accept,
                           Step... steps) {
        return new Request(id, method, new Template("https://example.test/" + SECRET), Map.of(), body, retry, accept,
                List.of(steps));
    }

    static Request get(Step... steps) {
        return request(PAGE, Method.GET, null, null, List.of(), steps);
    }

    static Specification specification(List<JwtIdentity> identities, String start, Function... functions) {
        Map<String, Function> byId = new LinkedHashMap<>();
        for (Function function : functions) {
            byId.put(function.id(), function);
        }
        return new Specification("test", "test", "topic", null, Map.of(), Map.of(), null, identities, byId, start);
    }

    static Specification specification(Function... functions) {
        return specification(List.of(), functions[0].id(), functions);
    }

    // the one diagnostic the lowering of the model gives
    static Diagnostic only(Specification model) {
        LoweredSpecification lowered = Lowering.lower(model);
        assertTrue(lowered.hasErrors());
        assertNull(lowered.specification());
        assertEquals(1, lowered.diagnostics().size(), lowered.diagnostics().toString());
        Diagnostic diagnostic = lowered.diagnostics().getFirst();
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
    void aCallOfAFunctionTheSpecificationDoesNotHave() {
        Call call = new Call("missing", Map.of(), List.of());
        assertDiagnostic(LoweringCodes.UNKNOWN_FUNCTION, FIRST_ITEM_STEP, "target",
                only(specification(get(items(call)))));
        Paginate paginate = new Paginate("loop", new Cursor("from", NEXT), new IsNull(NEXT), 0, false, call);
        assertDiagnostic(LoweringCodes.UNKNOWN_FUNCTION, StepAddress.of("loop").step(PAGE, 0), "target",
                only(specification(paginate)));
        assertDiagnostic(LoweringCodes.UNKNOWN_FUNCTION, null, "start",
                only(specification(List.of(), "missing", get())));
    }

    @Test
    void aBodySignedByAnIdentityTheSpecificationDoesNotHave() {
        Form body = new Form(new Template("assertion=${GRANT}"), new Sign("nobody", "GRANT"));
        Request post = request("grant", Method.POST, body, null, List.of());
        assertDiagnostic(LoweringCodes.UNKNOWN_IDENTITY, StepAddress.of("grant").part(BODY), "sign",
                only(specification(post)));
    }

    @Test
    void aStoreOutsideItems() {
        assertDiagnostic(LoweringCodes.STORE_OUTSIDE_ITEMS, FIRST_STEP, null, only(specification(get(store()))));
        // a function that only a step outside items calls stores outside items too
        Request document = request(DOCUMENT, Method.GET, null, null, List.of(), store());
        Diagnostic diagnostic = only(specification(get(new Call(DOCUMENT, Map.of(), List.of())), document));
        assertDiagnostic(LoweringCodes.STORE_OUTSIDE_ITEMS, StepAddress.of(DOCUMENT).step(STEPS, 0), null, diagnostic);
    }

    @Test
    void aNextInsideItems() {
        assertDiagnostic(LoweringCodes.NESTED_NEXT, FIRST_ITEM_STEP, null,
                only(specification(get(items(new Next(NEXT, jq(".next")))))));
    }

    @Test
    void aQueryLanguageTodaysNodesDoNotHave() {
        LanguageQuery key = new LanguageQuery("jsonpath", SECRET, null, Map.of());
        assertDiagnostic(LoweringCodes.UNKNOWN_LANGUAGE, FIRST_STEP.part(KEY), "language",
                only(specification(get(items(key, store())))));
    }

    @Test
    void aJqQueryWithAnInput() {
        LanguageQuery key = new LanguageQuery("jq", SECRET, jq(".item"), Map.of());
        assertDiagnostic(LoweringCodes.INPUT_NOT_TAKEN, FIRST_STEP.part(KEY), INPUT,
                only(specification(get(items(key, store())))));
    }

    @Test
    void aRegularExpressionWithoutAnInput() {
        LanguageQuery key = new LanguageQuery("regex", SECRET, null, Map.of());
        assertDiagnostic(LoweringCodes.INPUT_MISSING, FIRST_STEP.part(KEY), INPUT,
                only(specification(get(items(key, store())))));
    }

    @Test
    void aRegularExpressionWithBindings() {
        LanguageQuery key = new LanguageQuery("regex", SECRET, jq(ID), Map.of("name", "variable"));
        assertDiagnostic(LoweringCodes.BINDINGS_NOT_TAKEN, FIRST_STEP.part(KEY), "bindings",
                only(specification(get(items(key, store())))));
    }

    @Test
    void aBodyOnARequestThatSendsNone() {
        Request delete = request("remove", Method.DELETE, new Text(new Template(SECRET), null), null, List.of());
        assertDiagnostic(LoweringCodes.BODY_NOT_SENT, StepAddress.of("remove"), BODY, only(specification(delete)));
    }

    @Test
    void aRetryOnARequestThatIsNotAGet() {
        Request post = request("send", Method.POST, null, new Retry(404, Duration.ofSeconds(15)), List.of());
        assertDiagnostic(LoweringCodes.RETRY_NOT_TAKEN, StepAddress.of("send"), "retry", only(specification(post)));
    }

    @Test
    void anAcceptOfACodeTodaysNodesDoNotKnow() {
        Accept accept = new Accept(List.of(new StatusRange(200, 200), new StatusRange(429, 429)), null);
        Request get = request(PAGE, Method.GET, null, null, List.of(accept));
        assertDiagnostic(LoweringCodes.UNKNOWN_STATUS, StepAddress.of(PAGE).part("accept").index(0), "codes",
                only(specification(get)));
    }

    @Test
    void aPartWithACharsetTheJdkDoesNotHave() {
        Multipart body = new Multipart(List.of(new Part("file", null, new Template(SECRET), "no-such-charset")));
        Request post = request("upload", Method.POST, body, null, List.of());
        assertDiagnostic(LoweringCodes.UNKNOWN_CHARSET, StepAddress.of("upload").part(BODY).part("parts").index(0),
                "charset", only(specification(post)));
    }

    @Test
    void aRetryEveryLongerThanAWholeNumberOfOneUnitHolds() {
        Retry retry = new Retry(404, Duration.ofHours(Integer.MAX_VALUE + 1L));
        Request get = request(PAGE, Method.GET, null, retry, List.of());
        assertDiagnostic(LoweringCodes.OUT_OF_RANGE, StepAddress.of(PAGE).part("retry"), "every",
                only(specification(get)));
    }

    @Test
    void aNameTodaysNodesUseForSomethingElse() {
        Items items = new Items(jq(".items[]"), jq(ID), Map.of("position", jq(".other")), List.of(store()));
        assertDiagnostic(LoweringCodes.RESERVED_NAME, FIRST_STEP, "variables[position]",
                only(specification(get(items))));
        JwtIdentity identity = new JwtIdentity("maskinporten", "bundle", new Template("issuer"),
                new Template("audience"), new Template("scope"), new Template("30"),
                Map.of("issuer", new Template(SECRET)));
        assertDiagnostic(LoweringCodes.RESERVED_NAME, null, "identities[maskinporten]:claims[issuer]",
                only(specification(List.of(identity), PAGE, get())));
    }
}
