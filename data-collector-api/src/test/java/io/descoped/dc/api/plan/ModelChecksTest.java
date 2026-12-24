package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.OAuthProfile;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.auth.TokenBinding;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.plan.CheckModels.assertError;
import static io.descoped.dc.api.plan.CheckModels.assertFinding;
import static io.descoped.dc.api.plan.CheckModels.call;
import static io.descoped.dc.api.plan.CheckModels.each;
import static io.descoped.dc.api.plan.CheckModels.feed;
import static io.descoped.dc.api.plan.CheckModels.get;
import static io.descoped.dc.api.plan.CheckModels.items;
import static io.descoped.dc.api.plan.CheckModels.jq;
import static io.descoped.dc.api.plan.CheckModels.only;
import static io.descoped.dc.api.plan.CheckModels.request;
import static io.descoped.dc.api.plan.CheckModels.specification;
import static io.descoped.dc.api.plan.CheckModels.step;
import static io.descoped.dc.api.plan.CheckModels.store;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One test per check of {@link ModelChecks} and per severity, each with a small model built by hand: the exact code,
 * severity, address (with its call path where the finding depends on it) and field. Then the bounds and the order.
 */
class ModelChecksTest {

    private static final String PAGE = "page";
    private static final String LOOP = "loop";
    private static final String LIST = "list";
    private static final String DOCUMENT = "document";
    private static final String MISSING = "missing";
    private static final String UNUSED = "unused";
    private static final String A = "a";
    private static final String B = "b";
    private static final String GRANT = "grant";
    private static final String F = "f";
    private static final String TARGET = "target";
    private static final String SPLIT = "split";
    private static final String HEADERS = "headers";
    private static final Diagnostic.Severity WARNING = Diagnostic.Severity.WARNING;

    @Test
    void aWellFormedModelHasNoFinding() {
        Specification model = specification(feed(PAGE, items(new StreamItems(StreamFormat.JSON), store(),
                call(DOCUMENT))), get(DOCUMENT, store()));
        assertEquals(List.of(), ModelChecks.check(model));
    }

    @Test
    void theStartIsNotAFunction() {
        assertError(ModelCheckCodes.NO_START_FUNCTION, null, "start", only(specification(MISSING, get(PAGE))));
    }

    @Test
    void aCallOfAFunctionTheSpecificationDoesNotHave() {
        assertError(ModelCheckCodes.UNKNOWN_FUNCTION, step(PAGE, 0, 1), TARGET,
                only(specification(get(PAGE, items(store(), call(MISSING))))));
        assertError(ModelCheckCodes.UNKNOWN_FUNCTION, step(LOOP, 0), TARGET,
                only(specification(feed(LOOP, call(MISSING)))));
    }

    @Test
    void aCycleIsReportedOnceAtTheCallThatClosesIt() {
        // the start calls a twice, and a and b call each other: one cycle, at the first path that closes it
        Specification model = specification(get(LIST, call(A), call(A)), get(A, call(B)), get(B, call(A)));
        StepAddress closing = step(LIST, 0).function(A).step(CheckModels.STEPS, 0).function(B)
                .step(CheckModels.STEPS, 0);
        Diagnostic cycle = only(model);
        assertError(ModelCheckCodes.CYCLE, closing, TARGET, cycle);
        assertEquals("The functions call each other in a cycle: a -> b -> a", cycle.message());
    }

    // a request of a login may use another login, never one that uses it: a ring is reported once, at its first login
    @Test
    void loginsThatUseEachOtherInARing() {
        Login first = login(GRANT, "second");
        Login second = login("second", "third");
        Login third = login("third", GRANT);
        Diagnostic ring = only(withLogins(List.of(first, second, third), page("/page", null, null), SOURCE));
        assertError(AuthCodes.CYCLE, StepAddress.login(GRANT), null, ring);
        assertEquals("The logins grant, second, third use each other in a cycle: a login may use another, never one"
                + " that uses it", ring.message());
        assertError(AuthCodes.CYCLE, StepAddress.login(GRANT), null,
                only(withLogins(List.of(login(GRANT, GRANT)), page("/page", null, null), SOURCE)));
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(login(GRANT, "second"), login("second", null)),
                page("/page", null, null), SOURCE)), "a chain is no ring");
        assertError(ModelCheckCodes.UNKNOWN_AUTH, StepAddress.login(GRANT).part("requests").index(0), "login",
                only(withLogins(List.of(login(GRANT, "nobody")), page("/page", null, null), SOURCE)));
    }

    // an oauth login: its issuer, written in full, is an issuer identifier; a claim is never one dc sets
    @Test
    void anOAuthLoginHasAnIssuerAndNoClaimDcSets() {
        for (String issuer : List.of("https://maskinporten.no/", "https://login.example.no",
                "https://sts.example.no:8443/tenant", "${issuer}", "https://${host}/")) {
            assertEquals(List.of(), ModelChecks.check(withLogins(List.of(oauth(issuer, Map.of())),
                    page("/page", GRANT, null), SOURCE)), issuer);
        }
        for (String issuer : List.of("http://maskinporten.no/", "https://maskinporten.no/?a=b",
                "https://maskinporten.no/#here", "maskinporten.no", "https://user@maskinporten.no/")) {
            assertError(AuthCodes.NOT_AN_ISSUER, StepAddress.login(GRANT), "issuer", only(withLogins(List.of(
                    oauth(issuer, Map.of())), page("/page", GRANT, null), SOURCE)));
        }
        for (String claim : AuthCodes.RESERVED_CLAIMS) {
            assertError(AuthCodes.RESERVED_CLAIM, StepAddress.login(GRANT).part("claims").key(claim), null,
                    only(withLogins(List.of(oauth("https://maskinporten.no/", Map.of(claim, new Template("x")))),
                            page("/page", GRANT, null), SOURCE)));
        }
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(oauth("https://maskinporten.no/",
                Map.of("consumer_org", new Template("999999999")))), page("/page", GRANT, null), SOURCE)));
    }

    // a JWT bearer grant is signed: its client proves itself with a certificate or a key, never a secret or TLS, which
    // the client credentials grant takes; a claim line is a JWT bearer grant's alone
    @Test
    void aGrantTakesTheProofsAndTheClaimsItCanUse() {
        for (ClientProof.Kind kind : ClientProof.Kind.values()) {
            Specification bearer = withLogins(List.of(oauth(kind, OAuthGrant.JWT_BEARER, Map.of())),
                    page("/page", GRANT, null), SOURCE);
            if (kind == ClientProof.Kind.CERTIFICATE || kind == ClientProof.Kind.KEY) {
                assertEquals(List.of(), ModelChecks.check(bearer), kind::name);
            } else {
                assertError(AuthCodes.CLIENT_PROOF, StepAddress.login(GRANT).part("client"), null, only(bearer));
            }
            assertEquals(List.of(), ModelChecks.check(withLogins(List.of(oauth(kind, OAuthGrant.CLIENT_CREDENTIALS,
                    Map.of())), page("/page", GRANT, null), SOURCE)), kind::name);
        }
        assertError(AuthCodes.CLAIM_NOT_HERE, StepAddress.login(GRANT).part("claims").key("consumer_org"), null,
                only(withLogins(List.of(oauth(ClientProof.Kind.SECRET, OAuthGrant.CLIENT_CREDENTIALS,
                        Map.of("consumer_org", new Template("1")))), page("/page", GRANT, null), SOURCE)));
    }

    // bind tls needs client tls and a source whose certificate is that bundle: the resource server sees the
    // certificate the token is bound to
    @Test
    void bindTlsNeedsClientTlsAndTheSourcesCertificate() {
        Source certified = Source.unlimited(new Template("https://example.test/api"), Map.of(), "credential");
        Request page = page("/page", GRANT, null);
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(bound(ClientProof.Kind.TLS,
                OAuthGrant.CLIENT_CREDENTIALS, TokenBinding.TLS, null)), page, certified)));
        assertError(AuthCodes.TLS_BUNDLE, StepAddress.login(GRANT), "binding", only(withLogins(List.of(
                bound(ClientProof.Kind.KEY, OAuthGrant.CLIENT_CREDENTIALS, TokenBinding.TLS, null)), page, certified)));
        for (Source source : List.of(SOURCE, Source.unlimited(new Template("https://example.test/api"), Map.of(),
                "other"))) {
            assertError(AuthCodes.TLS_BUNDLE, StepAddress.login(GRANT), "binding", only(withLogins(List.of(
                    bound(ClientProof.Kind.TLS, OAuthGrant.CLIENT_CREDENTIALS, TokenBinding.TLS, null)), page,
                    source)));
        }
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(bound(ClientProof.Kind.SECRET,
                OAuthGrant.CLIENT_CREDENTIALS, TokenBinding.DPOP, null)), page, SOURCE)));
    }

    // profile fapi 2: client credentials or refresh token, never a shared secret, and a bound token; the HelseID shape
    // (client credentials, a key, DPoP) passes
    @Test
    void fapi2RefusesWhatFapi2DoesNotAllow() {
        Request page = page("/page", GRANT, null);
        for (OAuthGrant grant : List.of(OAuthGrant.CLIENT_CREDENTIALS, OAuthGrant.REFRESH_TOKEN)) {
            assertEquals(List.of(), ModelChecks.check(withLogins(List.of(bound(ClientProof.Kind.KEY, grant,
                    TokenBinding.DPOP, OAuthProfile.FAPI_2)), page, SOURCE)), grant::name);
        }
        assertError(AuthCodes.FAPI_GRANT, StepAddress.login(GRANT), "grant", only(withLogins(List.of(
                bound(ClientProof.Kind.CERTIFICATE, OAuthGrant.JWT_BEARER, TokenBinding.DPOP, OAuthProfile.FAPI_2)),
                page, SOURCE)));
        assertError(AuthCodes.FAPI_CLIENT_PROOF, StepAddress.login(GRANT).part("client"), null, only(withLogins(
                List.of(bound(ClientProof.Kind.SECRET, OAuthGrant.CLIENT_CREDENTIALS, TokenBinding.DPOP,
                        OAuthProfile.FAPI_2)), page, SOURCE)));
        assertError(AuthCodes.FAPI_UNBOUND, StepAddress.login(GRANT), "profile", only(withLogins(List.of(
                bound(ClientProof.Kind.KEY, OAuthGrant.CLIENT_CREDENTIALS, null, OAuthProfile.FAPI_2)), page,
                SOURCE)));
        // the Maskinporten shape: a JWT bearer grant, unbound
        List<String> codes = ModelChecks.check(withLogins(List.of(bound(ClientProof.Kind.CERTIFICATE,
                OAuthGrant.JWT_BEARER, null, OAuthProfile.FAPI_2)), page, SOURCE)).stream().map(Diagnostic::code)
                .toList();
        assertEquals(List.of(AuthCodes.FAPI_GRANT, AuthCodes.FAPI_UNBOUND), codes.stream().sorted().toList());
    }

    // audience token endpoint: for a login that signs, with a key or a certificate, by either grant; refused for one that
    // signs nothing (a shared secret, mutual TLS) and under profile fapi 2
    @Test
    void theTokenEndpointAudienceIsForALoginThatSignsAndNotUnderFapi2() {
        Request page = page("/page", GRANT, null);
        for (ClientProof.Kind kind : List.of(ClientProof.Kind.KEY, ClientProof.Kind.CERTIFICATE)) {
            for (OAuthGrant grant : List.of(OAuthGrant.CLIENT_CREDENTIALS, OAuthGrant.JWT_BEARER)) {
                assertEquals(List.of(), ModelChecks.check(withLogins(List.of(audience(kind, grant, null, null)), page,
                        SOURCE)), () -> kind + " " + grant);
            }
        }
        for (ClientProof.Kind kind : List.of(ClientProof.Kind.SECRET, ClientProof.Kind.TLS)) {
            assertError(AuthCodes.AUDIENCE_UNSIGNED, StepAddress.login(GRANT), "audience", only(withLogins(List.of(
                    audience(kind, OAuthGrant.CLIENT_CREDENTIALS, null, null)), page, SOURCE)));
        }
        assertError(AuthCodes.AUDIENCE_FAPI, StepAddress.login(GRANT), "audience", only(withLogins(List.of(
                audience(ClientProof.Kind.KEY, OAuthGrant.CLIENT_CREDENTIALS, TokenBinding.DPOP,
                        OAuthProfile.FAPI_2)), page, SOURCE)));
    }

    private static Login audience(ClientProof.Kind kind, OAuthGrant grant, TokenBinding binding,
                                  OAuthProfile profile) {
        return new OAuthLogin(GRANT, new Template("https://issuer.example/"), new Template("client"),
                new ClientProof(kind, "credential"), grant, null, null, null, null, null, List.of(), Map.of(),
                Audience.TOKEN_ENDPOINT, binding, profile, List.of());
    }

    private static Login bound(ClientProof.Kind kind, OAuthGrant grant, TokenBinding binding, OAuthProfile profile) {
        return new OAuthLogin(GRANT, new Template("https://issuer.example/"), new Template("client"),
                new ClientProof(kind, "credential"), grant, grant == OAuthGrant.REFRESH_TOKEN ? "refresh" : null, null, null,
                null, null, List.of(), Map.of(), Audience.ISSUER, binding, profile, List.of());
    }

    private static Login oauth(ClientProof.Kind kind, OAuthGrant grant, Map<String, Value> claims) {
        return new OAuthLogin(GRANT, new Template("https://issuer.example/"), new Template("client"),
                new ClientProof(kind, "credential"), grant, null, null, null, null, null, List.of(), claims, Audience.ISSUER, null, null, List.of());
    }

    private static Login oauth(String issuer, Map<String, Value> claims) {
        return new OAuthLogin(GRANT, new Template(issuer), new Template("client"), new ClientProof(ClientProof.Kind.CERTIFICATE, "bundle"), OAuthGrant.JWT_BEARER, null, null, null,
                new Template("scope"), null, List.of(), claims, Audience.ISSUER, null, null, List.of());
    }

    // a login whose one request uses the login named, or none
    private static Login login(String id, String uses) {
        return new RequestLogin(id, List.of(new LoginRequest(Method.POST, new Template("https://example.test/token"),
                uses, Map.of(), null, null, null, List.of(), List.of(new Next("token", jq(".token"))), null)),
                Map.of("Authorization", List.of(new Template("Bearer ${token}"))), List.of());
    }

    @Test
    void aRequestThatNamesALoginTheSpecificationDoesNotHave() {
        Request page = new Request(PAGE, List.of(), Method.GET, new Template("https://example.test/page"), "nobody",
                null, null, Map.of(),
                null, null, List.of(), List.of(items(store())));
        assertError(ModelCheckCodes.UNKNOWN_AUTH, StepAddress.of(PAGE), "login", only(specification(page)));
        Specification withLogin = withLogins(List.of(login(GRANT, Map.of(), null, jq(".token"))),
                new Request(PAGE, List.of(), Method.GET, new Template("https://example.test/page"), GRANT, null, null,
                        Map.of(), null, null, List.of(), List.of(items(store()))), SOURCE);
        assertEquals(List.of(), ModelChecks.check(withLogin));
    }

    // a login's headers go to the origin of the source's URL and to those it lists: a request whose URL, as its text
    // says, goes to another origin is an error at its URL; one whose origin its text does not say is the run's to hold
    @Test
    void aRequestWithALoginGoesToAnOriginTheLoginIsFor() {
        RequestLogin grant = login(GRANT, Map.of(), null, jq(".token"));
        for (String url : List.of("https://example.test/page", "/page", "https://EXAMPLE.test:443/page?a=${b}",
                "${next}", "https://${host}/page", "https://example.test")) {
            assertEquals(List.of(), ModelChecks.check(withLogins(List.of(grant), page(url, GRANT, null), SOURCE)),
                    url);
        }
        for (String url : List.of("https://other.test/page", "http://example.test/page",
                "https://example.test:8443/page", "https://other.test/page/${id}", "https://other.test?q=${q}")) {
            assertError(ModelCheckCodes.NOT_FOR_HOST, StepAddress.of(PAGE), "url",
                    only(withLogins(List.of(grant), page(url, GRANT, null), SOURCE)));
        }
        Login listing = new RequestLogin(GRANT, grant.requests(), grant.headers(), List.of(
                new Template("https://other.test"), new Template("https://${files}")));
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(listing),
                page("https://other.test/page", GRANT, null), SOURCE)), "an origin it lists");
        Login listed = new RequestLogin(GRANT, grant.requests(), grant.headers(), List.of(
                new Template("https://other.test/")));
        assertError(ModelCheckCodes.NOT_FOR_HOST, StepAddress.of(PAGE), "url", only(withLogins(List.of(listed),
                page("https://third.test/page", GRANT, null), SOURCE)));
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(listed), page("https://other.test/page", GRANT,
                null), null)), "without a source, the origins it lists");
        assertError(ModelCheckCodes.NOT_FOR_HOST, StepAddress.of(PAGE), "url", only(withLogins(List.of(grant),
                page("https://example.test/page", GRANT, null), null)));
    }

    // an origin a login lists, written in full, is an origin and nothing more
    @Test
    void anOriginALoginListsIsAnOrigin() {
        RequestLogin grant = login(GRANT, Map.of(), null, jq(".token"));
        for (String origin : List.of("https://other.test/files", "other.test", "ftp://other.test",
                "https://other.test?a=1", "https://user@other.test")) {
            Login listing = new RequestLogin(GRANT, grant.requests(), grant.headers(), List.of(new Template(origin)));
            assertError(ModelCheckCodes.NOT_AN_ORIGIN, StepAddress.login(GRANT).part("origins").index(0), null,
                    only(withLogins(List.of(listing), page("/page", GRANT, null), SOURCE)));
        }
    }

    // a request's own signer signs for the origin of the source's URL, which the specification must have
    @Test
    void aRequestSignedByItsOwnSignerGoesToTheSource() {
        Signer signer = new Signer("hmac", "sha256", Map.of("key", new Setting("k")));
        assertEquals(List.of(), ModelChecks.check(withLogins(List.of(), page("/page", null, signer), SOURCE)));
        assertError(ModelCheckCodes.NOT_FOR_HOST, StepAddress.of(PAGE), "url",
                only(withLogins(List.of(), page("https://other.test/page", null, signer), SOURCE)));
        assertError(ModelCheckCodes.NO_SOURCE, StepAddress.of(PAGE), "signer",
                only(withLogins(List.of(), page("https://example.test/page", null, signer), null)));
    }

    private static Request page(String url, String login, Signer signer) {
        return new Request(PAGE, List.of(), Method.GET, new Template(url), login, signer, null, Map.of(), null, null,
                List.of(), List.of(items(store())));
    }

    @Test
    void aLoginIsCheckedAsARequestIs() {
        StepAddress request = StepAddress.login(GRANT).part("requests").index(0);
        Login badHeader = login(GRANT, Map.of("Bad Name", List.of(new Template("v"))), null, jq(".token"));
        assertError(ModelCheckCodes.HEADER_NAME, request, "headers",
                only(withLogins(List.of(badHeader), get(PAGE, items(store())))));
        Login streamed = login(GRANT, Map.of(), null, new StreamItems(StreamFormat.JSON));
        assertError(ModelCheckCodes.MISPLACED_STREAM_ITEMS, request.part("next").index(0), "query",
                only(withLogins(List.of(streamed), get(PAGE, items(store())))));
        assertEquals("auth grant:requests[0]:next[0]", request.part("next").index(0).toString());
    }

    private static RequestLogin login(String id, Map<String, List<Value>> headers, Form body,
                                      io.descoped.dc.api.model.Query next) {
        return new RequestLogin(id, List.of(new LoginRequest(Method.POST, new Template("https://example.test/token"),
                null, headers,
                null, body, null, List.of(), List.of(new Next("token", next)), null)),
                Map.of("Authorization", List.of(new Template("Bearer ${token}"))), List.of());
    }

    private static final Source SOURCE = Source.unlimited(new Template("https://example.test/api"), Map.of(), null);

    private static Specification withLogins(List<Login> logins, Request start) {
        return withLogins(logins, start, null);
    }

    private static Specification withLogins(List<Login> logins, Request start, Source source) {
        return new Specification("test", "test", Map.of(), new Template("topic"), Map.of(), source, logins,
                Map.of(start.id(), start), start.id());
    }

    @Test
    void moreThanOneItemsInAFunction() {
        assertError(ModelCheckCodes.MORE_THAN_ONE_ITEMS, step(PAGE, 2), null,
                only(specification(get(PAGE, items(store()), each(), items(store())))));
    }

    @Test
    void anItemsInsideItemsOrEach() {
        assertError(ModelCheckCodes.NESTED_ITEMS, step(PAGE, 0, 0), null,
                only(specification(get(PAGE, items(items(store()))))));
        assertError(ModelCheckCodes.NESTED_ITEMS, step(PAGE, 0, 0), null,
                only(specification(get(PAGE, each(items(store()))))));
    }

    @Test
    void anItemsInsideItemsThroughACallIsReportedWithItsCallPath() {
        Specification model = specification(get(LIST, items(store(), call(DOCUMENT))), get(DOCUMENT, items(store())));
        assertError(ModelCheckCodes.NESTED_ITEMS, step(LIST, 0, 1).function(DOCUMENT).step(CheckModels.STEPS, 0),
                null, only(model));
        // an each in the called function makes the items under it nested where it is written: reported once, there
        Specification throughEach = specification(get(LIST, each(call(DOCUMENT))), get(DOCUMENT, each(items(store()))));
        assertError(ModelCheckCodes.NESTED_ITEMS, step(DOCUMENT, 0, 0), null, only(throughEach));
    }

    @Test
    void aNextOfAnotherNameThanTheStart() {
        Feed feed = feed(LOOP, items(store()));
        Feed other = new Feed(LOOP, List.of(), feed.url(), null, null, null, Map.of(), null, List.of(), feed.start(),
                feed.steps(),
                new Next(CheckModels.NEXT, jq(".next")), null, List.of(), null);
        Diagnostic finding = only(specification(other));
        assertError(ModelCheckCodes.NEXT_NAME, StepAddress.of(LOOP).part("next"), "name", finding);
        assertEquals("The next value of the feed loop is named next, and its paging value is from: a feed has one"
                + " paging value, which its start and its next name", finding.message());
    }

    @Test
    void aStoreOutsideItems() {
        assertError(ModelCheckCodes.STORE_OUTSIDE_ITEMS, step(PAGE, 0), null, only(specification(get(PAGE, store()))));
        assertError(ModelCheckCodes.STORE_OUTSIDE_ITEMS, step(PAGE, 0, 0), null,
                only(specification(get(PAGE, each(store())))));
        assertEquals(List.of(), ModelChecks.check(specification(get(PAGE, items(each(store()))))));
    }

    // the function document is called from inside items and from outside: only the path from outside is reported
    @Test
    void aStoreIsCheckedPerCallPath() {
        Specification model = specification(get(LIST, call(DOCUMENT), items(store(), call(DOCUMENT))),
                get(DOCUMENT, store()));
        assertError(ModelCheckCodes.STORE_OUTSIDE_ITEMS, step(LIST, 0).function(DOCUMENT).step(CheckModels.STEPS, 0),
                null, only(model));
        Specification insideOnly = specification(get(LIST, items(store(), call(DOCUMENT))), get(DOCUMENT, store()));
        assertEquals(List.of(), ModelChecks.check(insideOnly));
        // a feed's store is outside items as a request's is
        assertError(ModelCheckCodes.STORE_OUTSIDE_ITEMS, step(LOOP, 0), null, only(specification(feed(LOOP, store()))));
    }

    @Test
    void streamItemsElsewhereThanTheSplitOfItemsDirectlyInARequest() {
        StreamItems json = new StreamItems(StreamFormat.JSON);
        StreamItems xml = new StreamItems(StreamFormat.XML);
        assertError(ModelCheckCodes.MISPLACED_STREAM_ITEMS, step(PAGE, 0), "key",
                only(specification(get(PAGE, new Items(jq(".items[]"), xml, Map.of(), List.of(store()))))));
        assertError(ModelCheckCodes.MISPLACED_STREAM_ITEMS, step(PAGE, 0), SPLIT,
                only(specification(get(PAGE, new Each(json, List.of())))));
        Feed feed = feed(PAGE, items(store()));
        assertError(ModelCheckCodes.MISPLACED_STREAM_ITEMS, StepAddress.of(PAGE).part("next"), "query",
                only(specification(new Feed(PAGE, List.of(), feed.url(), null, null, null, Map.of(), null, List.of(),
                        feed.start(),
                        feed.steps(), new Next(CheckModels.FROM, json), null, List.of(), null))));
        Call call = new Call(PAGE, Map.of("argument", xml));
        assertError(ModelCheckCodes.MISPLACED_STREAM_ITEMS, step(LIST, 0), "arguments",
                only(specification(get(LIST, call), get(PAGE, List.of("argument")))));
        LanguageQuery afterStream = new LanguageQuery("regex", "[0-9]+", json, Map.of());
        assertError(ModelCheckCodes.MISPLACED_STREAM_ITEMS, step(PAGE, 0), SPLIT,
                only(specification(get(PAGE, items(afterStream, store())))));
        List<Diagnostic> nested = ModelChecks.check(specification(get(PAGE, items(items(json, store())))));
        assertEquals(List.of(ModelCheckCodes.MISPLACED_STREAM_ITEMS, ModelCheckCodes.NESTED_ITEMS),
                nested.stream().map(Diagnostic::code).toList());
    }

    @Test
    void aCallGivesEveryParameterOfItsFunctionAndNothingElse() {
        Call one = new Call(PAGE, Map.of(A, jq(".a")));
        assertError(ModelCheckCodes.MISSING_ARGUMENT, step(LIST, 0), "arguments",
                only(specification(get(LIST, one), get(PAGE, List.of(A, B)))));
        Call two = new Call(PAGE, Map.of(A, jq(".a"), B, jq(".b")));
        assertError(ModelCheckCodes.UNKNOWN_ARGUMENT, step(LIST, 0), "arguments",
                only(specification(get(LIST, two), get(PAGE, List.of(A)))));
        Call bare = new Call(PAGE, Map.of(A, new Reference(A)));
        assertEquals(List.of(), ModelChecks.check(specification(get(LIST, bare), get(PAGE, List.of(A)))));
    }

    @Test
    void theStartFunctionTakesNoParameter() {
        assertError(ModelCheckCodes.START_PARAMETERS, StepAddress.of(PAGE), "parameters",
                only(specification(get(PAGE, List.of(A)))));
    }

    @Test
    void keyAndTheSettingsOfATaskAreNoNamesToDeclare() {
        assertError(ModelCheckCodes.RESERVED_NAME, StepAddress.of(PAGE), "parameters",
                only(specification(get(LIST, new Call(PAGE, Map.of("key", jq(".k")))), get(PAGE, List.of("key")))));
        assertError(ModelCheckCodes.RESERVED_NAME, step(PAGE, 0).part("variables").key("key"), null,
                only(specification(get(PAGE, new Items(jq(".items[]"), jq(".id"), Map.of("key", jq(".k")),
                        List.of(store()))))));
        for (String name : List.of("key", "limit", "read-ahead", "debug")) {
            assertError(ModelCheckCodes.RESERVED_NAME, null, "parameters[" + name + "]",
                    only(specification(Map.of(name, new Literal(1L)), null, get(PAGE))));
        }
    }

    @Test
    void aNameAFunctionSeesIsOneValue() {
        Map<String, Value> parameters = Map.of(A, new Literal(1L));
        assertError(ModelCheckCodes.NAME_TAKEN, StepAddress.of(PAGE), "parameters",
                only(specification(parameters, null, get(LIST, new Call(PAGE, Map.of(A, jq(".a")))),
                        get(PAGE, List.of(A)))));
        Feed feed = feed(LOOP, items(store()));
        Feed takesItsPagingValue = new Feed(LOOP, List.of(CheckModels.FROM), feed.url(), null, null, null, Map.of(), null,
                List.of(), feed.start(), feed.steps(), feed.next(), null, List.of(), null);
        assertError(ModelCheckCodes.NAME_TAKEN, StepAddress.of(LOOP).part("start"), "name",
                only(specification(get(LIST, new Call(LOOP, Map.of(CheckModels.FROM, jq(".f")))),
                        takesItsPagingValue)));
        assertError(ModelCheckCodes.NAME_TAKEN, step(PAGE, 0).part("variables").key(A), null,
                only(specification(parameters, null, get(PAGE, new Items(jq(".items[]"), jq(".id"),
                        Map.of(A, jq(".a")), List.of(store()))))));
    }

    @Test
    void aUrlThatStartsWithASlashNeedsASource() {
        Request relative = new Request(PAGE, List.of(), Method.GET, new Template("/items"), null, null, null, Map.of(), null,
                null, List.of(), List.of());
        assertError(ModelCheckCodes.NO_SOURCE, StepAddress.of(PAGE), "url",
                only(specification(Map.of(), null, relative)));
        Source source = Source.unlimited(new Template("https://example.org"), Map.of(), null);
        assertEquals(List.of(), ModelChecks.check(specification(Map.of(), source, relative)));
        Request filled = new Request(PAGE, List.of(), Method.GET, new Template("${url}"), null, null, null, Map.of(), null,
                null, List.of(), List.of());
        assertEquals(List.of(), ModelChecks.check(specification(Map.of("url", new Template("u")), null, filled)));
    }

    @Test
    void aFunctionNoCallPathReaches() {
        Specification model = specification(get(PAGE), get(UNUSED, call(MISSING)));
        List<Diagnostic> diagnostics = ModelChecks.check(model);
        assertEquals(2, diagnostics.size(), diagnostics.toString());
        assertFinding(ModelCheckCodes.UNREACHABLE_FUNCTION, WARNING, StepAddress.of(UNUSED), null,
                diagnostics.get(0));
        // the checks that do not depend on the call path are made on every function, reached or not
        assertError(ModelCheckCodes.UNKNOWN_FUNCTION, step(UNUSED, 0), TARGET, diagnostics.get(1));
    }

    @Test
    void headersWhoseNamesDifferOnlyInCase() {
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        headers.put("Accept", List.of(new Template("application/json")));
        headers.put("accept", List.of(new Template("text/xml")));
        assertFinding(ModelCheckCodes.HEADER_CASE, WARNING, StepAddress.of(PAGE), HEADERS,
                only(specification(request(PAGE, headers, null))));
        assertFinding(ModelCheckCodes.HEADER_CASE, WARNING, null, HEADERS,
                only(specification(headers, List.of(), PAGE, get(PAGE))));
    }

    @Test
    void aHeaderWhoseNameIsNotATokenOfHttp() {
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        headers.put("X-Api.Version", List.of(new Template("1")));
        headers.put("X Api", List.of(new Template("1")));
        Diagnostic inRequest = only(specification(request(PAGE, headers, null)));
        assertFinding(ModelCheckCodes.HEADER_NAME, Diagnostic.Severity.ERROR, StepAddress.of(PAGE), HEADERS, inRequest);
        assertTrue(inRequest.message().startsWith("The header X Api of the request "), inRequest::message);
        assertFinding(ModelCheckCodes.HEADER_NAME, Diagnostic.Severity.ERROR, null, HEADERS,
                only(specification(Map.of("a:b", List.of(new Template("1"))), List.of(), PAGE, get(PAGE))));
    }

    @Test
    void aHeaderNameIsShownShortAndWithoutInvisibleCharacters() {
        String name = "bad\r\nname\u00e9" + "x".repeat(60);
        Diagnostic diagnostic = only(specification(Map.of(name, List.of(new Template("1"))), List.of(), PAGE,
                get(PAGE)));
        assertEquals(ModelCheckCodes.HEADER_NAME, diagnostic.code());
        assertTrue(diagnostic.message().startsWith("The header bad??name?" + "x".repeat(30) + "... of "),
                diagnostic::message);
    }

    // eight functions, each calling the next four times, the last with items: about 55 000 steps along the call paths
    @Test
    void aModelThatCallsDeeplyAndWidelyStaysWithinTheLimit() {
        assertEquals(List.of(), ModelChecks.check(fanOut(8)));
    }

    @Test
    void aModelLargerThanTheChecksFollowGetsTheLimitsError() {
        // ten functions, each calling the next four times: more than 260 000 steps, and no warning of reach
        assertError(ModelCheckCodes.TOO_LARGE, null, null, only(fanOut(10)));
        // a chain of 600 calls has an address deeper than the limit
        List<Function> chain = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            chain.add(get(F + i, call(F + (i + 1))));
        }
        chain.add(get("f600"));
        assertError(ModelCheckCodes.TOO_LARGE, null, null, only(specification(chain.toArray(Function[]::new))));
        // eaches nested 5 000 deep in one function: no recursion, so no overflow of the stack
        Step nested = store();
        for (int i = 0; i < 5_000; i++) {
            nested = each(nested);
        }
        List<Diagnostic> deep = ModelChecks.check(specification(get(PAGE, items(nested))));
        assertEquals(List.of(ModelCheckCodes.TOO_LARGE), deep.stream().map(Diagnostic::code).distinct().toList());
    }

    @Test
    void theFindingsAreOrderedByAddress() {
        Specification model = specification(MISSING, get(B, store(), call(MISSING)), get(A, items(items(store()))));
        List<String> order = ModelChecks.check(model).stream().map(Diagnostic::toString).toList();
        assertEquals(List.of(
                "ERROR check.no-start-function (specification) (start): The specification starts at the function"
                        + " missing, which it does not have",
                "ERROR check.nested-items a#0.0: An items step is inside another items step or an each step",
                "ERROR check.unknown-function b#1 (target): The call names the function missing, which the"
                        + " specification does not have"), order);
    }

    @Test
    void aModelIsRequired() {
        assertThrows(NullPointerException.class, () -> ModelChecks.check(null));
    }

    private static Specification fanOut(int depth) {
        List<Function> functions = new ArrayList<>();
        for (int i = 0; i < depth - 1; i++) {
            String target = F + (i + 1);
            functions.add(get(F + i, call(target), call(target), call(target), call(target)));
        }
        functions.add(get(F + (depth - 1), items(store())));
        return specification(functions.toArray(Function[]::new));
    }
}
