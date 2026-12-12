package io.descoped.dc.api.model;

import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Each;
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
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static io.descoped.dc.api.model.Models.call;
import static io.descoped.dc.api.model.Models.code;
import static io.descoped.dc.api.model.Models.jq;
import static io.descoped.dc.api.model.Models.ordered;
import static io.descoped.dc.api.model.Models.store;
import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

// the records refuse a missing required part, a blank name and a number out of range, hold unmodifiable copies of
// their lists and maps in the order given, and hold null where a part is optional
class ModelRecordsTest {

    private static final String ID = "id";
    private static final String NAME = "name";
    private static final String OTHER = "other";
    private static final Template TEMPLATE = new Template("text");
    private static final Template TOPIC = new Template("t");
    private static final Template URL = new Template("https://example.org");
    private static final Setting SETTING = new Setting("setting");
    private static final LanguageQuery QUERY = jq(".");
    private static final Call CALL = call("target");
    private static final Start START = Start.of("page", new Literal(1L));
    private static final Next NEXT = new Next("page", jq(".next"));
    private static final Duration SECOND = Duration.ofSeconds(1);
    // keys out of alphabetical order, so a sorted copy would show
    private static final List<String> KEYS = List.of("zeta", "alpha", "mid");

    @Test
    void theRootRefusesAMissingPart() {
        Map<String, Function> functions = Map.of();
        Map<String, Value> nullParameter = mapOfNull();
        Map<String, List<Value>> nullHeaderValue = ordered(entry("h", listOfNull()));
        Map<String, Value> nullClaim = mapOfNull();
        ClientProof certificate = new ClientProof(ClientProof.Kind.CERTIFICATE, "b");
        assertThrows(NullPointerException.class, () -> new Specification(null, NAME, Map.of(), TOPIC, Map.of(), null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, null, Map.of(), TOPIC, Map.of(), null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, null, TOPIC, Map.of(), null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, Map.of(), null, Map.of(), null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, null, null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, nullParameter, null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> Source.unlimited(null, Map.of(), null));
        assertThrows(NullPointerException.class, () -> Source.unlimited(TEMPLATE, null, null));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, Map.of(), null, null, functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, Map.of(), null, List.of(), null, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, Map.of(), null, List.of(), functions, null));
        assertThrows(NullPointerException.class, () -> Source.unlimited(URL, nullHeaderValue, null));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(null, TEMPLATE, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, null, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, null, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, null, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, certificate, null, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, null, Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), null, Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), nullClaim, Audience.ISSUER, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, null));
        assertThrows(NullPointerException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, certificate, OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), null, null, null, List.of()));
    }

    @Test
    void theFunctionsRefuseAMissingPart() {
        List<String> nullParameter = listOfNull();
        List<Step> nullStep = listOfNull();
        assertThrows(NullPointerException.class, () -> new Request(null, List.of(), Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, List.of(), null, TEMPLATE, null, null, null, Map.of(),
                null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, List.of(), Method.GET, null, null, null, null,
                Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, null, Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, nullParameter, Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Feed(ID, null, TEMPLATE, null, null, null, Map.of(), null,
                List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null,
                null, null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, List.of(), nullStep));
        assertThrows(NullPointerException.class, () -> new Feed(null, List.of(), TEMPLATE, null, null, null, Map.of(), null,
                List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), null, null, null, null, Map.of(), null,
                List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), TEMPLATE, null, null, null, null, null,
                List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), TEMPLATE, null, null, null, Map.of(), null,
                null, START, List.of(), NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), TEMPLATE, null, null, null, Map.of(), null,
                List.of(), null, List.of(), NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), TEMPLATE, null, null, null, Map.of(), null,
                List.of(), START, null, NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), TEMPLATE, null, null, null, Map.of(), null,
                List.of(), START, nullStep, NEXT, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, List.of(), TEMPLATE, null, null, null, Map.of(), null,
                List.of(), START, List.of(), null, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Start(null, TEMPLATE, null, null));
        assertThrows(NullPointerException.class, () -> Start.of("page", null));
        assertThrows(NullPointerException.class, () -> Start.get("page", null, QUERY));
        assertThrows(NullPointerException.class, () -> Start.get("page", TEMPLATE, null));
        assertThrows(NullPointerException.class, () -> new Stop(null, Comparison.EQUAL, QUERY));
        assertThrows(NullPointerException.class, () -> new Stop(QUERY, null, QUERY));
        assertThrows(NullPointerException.class, () -> new Stop(QUERY, Comparison.EQUAL, null));
    }

    @Test
    void theStepsRefuseAMissingPart() {
        Map<String, Query> nullArgument = mapOfNull();
        Map<String, Value> nullState = mapOfNull();
        List<String> nullYield = listOfNull();
        assertThrows(NullPointerException.class, () -> new Call(null, Map.of()));
        assertThrows(NullPointerException.class, () -> new Call("t", null));
        assertThrows(NullPointerException.class, () -> new Call("t", nullArgument));
        assertThrows(NullPointerException.class, () -> new Items(null, QUERY, Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Items(QUERY, null, Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Items(QUERY, QUERY, null, List.of()));
        assertThrows(NullPointerException.class, () -> new Items(QUERY, QUERY, Map.of(), null));
        assertThrows(NullPointerException.class, () -> new StoreStep(null, Map.of()));
        assertThrows(NullPointerException.class, () -> new StoreStep(TEMPLATE, null));
        assertThrows(NullPointerException.class, () -> new StoreStep(TEMPLATE, nullState));
        assertThrows(NullPointerException.class, () -> new Next(null, QUERY));
        assertThrows(NullPointerException.class, () -> new Next(NAME, null));
        assertThrows(NullPointerException.class, () -> new Each(null, List.of()));
        assertThrows(NullPointerException.class, () -> new Each(QUERY, null));
        assertThrows(NullPointerException.class, () -> new ProcessStep(null, List.of()));
        assertThrows(NullPointerException.class, () -> new ProcessStep("p", null));
        assertThrows(NullPointerException.class, () -> new ProcessStep("p", nullYield));
    }

    @Test
    void theValuesAnswersAndBodiesRefuseAMissingPart() {
        List<FunctionArgument> nullArgument = listOfNull();
        List<StatusRange> nullCode = listOfNull();
        List<String> values = List.of("v");
        List<Part> nullPart = listOfNull();
        assertThrows(NullPointerException.class, () -> new Template(null));
        assertThrows(NullPointerException.class, () -> new Setting(null));
        assertThrows(NullPointerException.class, () -> new FunctionCall("p", "f", null));
        assertThrows(NullPointerException.class, () -> new FunctionCall("p", "f", nullArgument));
        assertThrows(NullPointerException.class, () -> new Literal(null));
        assertThrows(NullPointerException.class, () -> new Accept(null, null));
        assertThrows(NullPointerException.class, () -> new Accept(nullCode, null));
        assertThrows(NullPointerException.class, () -> new AcceptWhen(null, values));
        assertThrows(NullPointerException.class, () -> new AcceptWhen(QUERY, null));
        assertThrows(NullPointerException.class, () -> new Retry(500, null));
        assertThrows(IllegalArgumentException.class, () -> new CarryStarted(Duration.ZERO, null, null));
        Duration negative = Duration.ofMinutes(-10);
        assertThrows(IllegalArgumentException.class, () -> new CarryStarted(negative, null, null));
        assertThrows(NullPointerException.class, () -> new Text(null));
        assertThrows(NullPointerException.class, () -> new Form(null));
        assertThrows(NullPointerException.class, () -> new Multipart(null));
        assertThrows(NullPointerException.class, () -> new Multipart(nullPart));
        assertThrows(NullPointerException.class, () -> new Part(null, null, TEMPLATE, null));
        assertThrows(NullPointerException.class, () -> new Part(NAME, null, null, null));
    }

    @Test
    void theQueriesRefuseAMissingPart() {
        Map<String, String> nullBinding = mapOfNull();
        assertThrows(NullPointerException.class, () -> new LanguageQuery(null, ".", null, Map.of()));
        assertThrows(NullPointerException.class, () -> new LanguageQuery(Models.JQ, null, null, Map.of()));
        assertThrows(NullPointerException.class, () -> new LanguageQuery(Models.JQ, ".", null, null));
        assertThrows(NullPointerException.class, () -> new LanguageQuery(Models.JQ, ".", null, nullBinding));
        assertThrows(NullPointerException.class, () -> new StreamItems(null));
    }

    @Test
    void aNameOrAnIdIsNotBlank() {
        Template blankTopic = new Template("");
        Map<String, Value> blankParameter = ordered(entry(" ", TEMPLATE));
        Map<String, List<Value>> blankHeader = ordered(entry("", List.of(TEMPLATE)));
        Map<String, Query> blankArgument = ordered(entry(" ", QUERY));
        List<String> blankParameterName = List.of(" ");
        List<String> twice = List.of("a", "a");
        List<String> blankYield = List.of("");
        Map<String, String> blankBinding = ordered(entry("a", " "));
        ClientProof key = new ClientProof(ClientProof.Kind.KEY, "k");
        assertThrows(IllegalArgumentException.class, () -> new Specification(" ", NAME, Map.of(), TOPIC, Map.of(), null, List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, Map.of(), blankTopic, Map.of(), null, List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> Source.unlimited(URL, Map.of(), " "));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, blankParameter, null, List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> new Request("", List.of(), Method.GET, TEMPLATE, null, null, null,
                Map.of(), null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null,
                blankHeader, null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Feed(" ", List.of(), TEMPLATE, null, null, null, Map.of(),
                null, List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> new Feed(ID, List.of(), TEMPLATE, " ", null, null, Map.of(), null,
                List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> Start.of(" ", TEMPLATE));
        assertThrows(IllegalArgumentException.class, () -> new Call(" ", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Call("t", blankArgument));
        assertThrows(IllegalArgumentException.class, () -> new Request(ID, blankParameterName, Method.GET, TEMPLATE, null,
                null, null, Map.of(), null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Request(ID, twice, Method.GET, TEMPLATE,
                null, null, null, Map.of(), null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Feed(ID, twice, TEMPLATE, null, null, null,
                Map.of(), null, List.of(), START, List.of(), NEXT, null, List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> new Next("", QUERY));
        assertThrows(IllegalArgumentException.class, () -> new ProcessStep("p", blankYield));
        assertThrows(IllegalArgumentException.class, () -> new Part(NAME, null, TEMPLATE, " "));
        assertThrows(IllegalArgumentException.class, () -> new Setting(" "));
        assertThrows(IllegalArgumentException.class, () -> new FunctionCall(" ", "f", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new LanguageQuery(" ", ".", null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new LanguageQuery(Models.JQ, ".", null, blankBinding));
        assertThrows(IllegalArgumentException.class, () -> new ClientProof(ClientProof.Kind.CERTIFICATE, " "));
        // a refresh token is named for the refresh token grant, and for no other; never blank
        assertThrows(IllegalArgumentException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, key, OAuthGrant.REFRESH_TOKEN, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, key, OAuthGrant.CLIENT_CREDENTIALS, "refresh", null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new OAuthLogin(ID, TEMPLATE, TEMPLATE, key, OAuthGrant.REFRESH_TOKEN, " ", null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new LoginRequest(Method.GET, TEMPLATE, " ", Map.of(), null, null, null, List.of(), List.of(), null));
    }

    @Test
    void aNumberIsInItsRange() {
        assertThrows(IllegalArgumentException.class, () -> new Start("page", TEMPLATE, TEMPLATE, QUERY));
        assertThrows(IllegalArgumentException.class, () -> new Start("page", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new Start("page", null, TEMPLATE, null));
        assertThrows(IllegalArgumentException.class, () -> new StatusRange(99, 200));
        assertThrows(IllegalArgumentException.class, () -> new StatusRange(200, 600));
        assertThrows(IllegalArgumentException.class, () -> new StatusRange(206, 200));
        assertThrows(IllegalArgumentException.class, () -> new Retry(600, SECOND));
        assertThrows(IllegalArgumentException.class, () -> new Retry(404, Duration.ZERO));
        Duration negative = Duration.ofSeconds(-1);
        assertThrows(IllegalArgumentException.class, () -> new Retry(404, negative));
        assertThrows(IllegalArgumentException.class, () -> new Accept(List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> new AcceptWhen(QUERY, List.of()));
        assertEquals(new StatusRange(100, 599), new StatusRange(100, 599));
    }

    // a literal is a whole number or a boolean, and its text is the value as written
    @Test
    void aLiteralIsALongOrABoolean() {
        assertThrows(IllegalArgumentException.class, () -> new Literal("5"));
        assertThrows(IllegalArgumentException.class, () -> new Literal(5));
        assertThrows(IllegalArgumentException.class, () -> new Literal(5.0));
        assertEquals("-5", new Literal(-5L).text());
        assertEquals("true", new Literal(true).text());
        assertEquals(new Literal(5L), new Literal(5L));
    }

    // a ${ in a text holds a name or a call and its }; a call names its provider and function with names, and a
    // text it is given is plain
    @Test
    void aTextAndACallHoldWhatTheTextCanSay() {
        assertThrows(IllegalArgumentException.class, () -> new Template("${}"));
        assertThrows(IllegalArgumentException.class, () -> new Template("${a + 1}"));
        assertThrows(IllegalArgumentException.class, () -> new Template("${a"));
        assertThrows(IllegalArgumentException.class, () -> new FunctionCall("a.b", "f", List.of()));
        List<FunctionArgument> notPlain = List.of(new Template("${a}"));
        assertThrows(IllegalArgumentException.class, () -> new FunctionCall("p", "f", notPlain));
        assertEquals("sign.hmac(a, 'it''s', 2, true, setting 'k')", new FunctionCall("sign", "hmac", List.of(
                new Reference("a"), new Template("it's"), new Literal(2L), new Literal(true), new Setting("k"))).text());
        assertEquals("setting 'it''s'", new Setting("it's").text());
        assertEquals(List.of(new Template.Plain("/"), new Template.Name("a"), new Template.Call(
                new FunctionCall("s", "f", List.of(new Reference("b"))))), new Template("/${a}${s.f(b)}").parts());
    }

    @Test
    void aHeaderHasAValue() {
        Map<String, List<Value>> empty = ordered(entry("accept", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null,
                empty, null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> Source.unlimited(URL, empty, null));
    }

    @Test
    void aFunctionIsUnderItsOwnId() {
        Map<String, Function> functions = ordered(entry(OTHER, feed(ID)));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, Map.of(), TOPIC, Map.of(), null, List.of(), functions, ID));
    }

    @Test
    void theRootHoldsCopiesInTheOrderGiven() {
        Map<String, List<Value>> headers = ordered(entry("zeta", new ArrayList<>(List.of(TEMPLATE, SETTING))), entry("alpha", new ArrayList<>(List.of(TEMPLATE))));
        Map<String, Value> parameters = valuesByKey(SETTING);
        List<Login> logins = new ArrayList<>(List.of(login("b"), login("a")));
        Map<String, Function> functions = Models.functions(feed("zeta"), feed("alpha"));
        Specification specification = new Specification(ID, NAME, Map.of(), TOPIC, parameters, Source.unlimited(URL, headers, null), logins, functions, "zeta");

        assertEquals(List.of("zeta", "alpha"), List.copyOf(specification.sourceHeaders().keySet()));
        assertMapCopied(headers, specification::sourceHeaders, List.of());
        // each list of values is copied too
        headers.get("zeta").add(TEMPLATE);
        assertEquals(List.of(TEMPLATE, SETTING), specification.sourceHeaders().get("zeta"));
        List<Value> zeta = specification.sourceHeaders().get("zeta");
        assertThrows(UnsupportedOperationException.class, () -> zeta.add(TEMPLATE));
        assertMapCopied(parameters, specification::parameters, TEMPLATE);
        assertListCopied(logins, specification::logins, login("c"));
        assertMapCopied(functions, specification::functions, feed("added"));
        OAuthLogin login = new OAuthLogin(ID, TEMPLATE, TEMPLATE, new ClientProof(ClientProof.Kind.CERTIFICATE, "b"), OAuthGrant.JWT_BEARER, null, null, null, null, null,
                new ArrayList<>(List.of(TEMPLATE)), valuesByKey(TEMPLATE), Audience.ISSUER, null, null, new ArrayList<>(List.of(TEMPLATE)));
        assertMapCopied(valuesByKey(TEMPLATE), login::claims, SETTING);
        assertListCopied(new ArrayList<>(List.of(TEMPLATE)), login::resources, SETTING);
        assertListCopied(new ArrayList<>(List.of(TEMPLATE)), login::origins, SETTING);
    }

    @Test
    void theFunctionsAndStepsHoldCopiesInTheOrderGiven() {
        Map<String, List<Value>> headers = ordered(entry("zeta", List.of(TEMPLATE)), entry("alpha", List.of(SETTING)));
        List<Accept> accept = new ArrayList<>(List.of(new Accept(List.of(code(404)), null), new Accept(List.of(code(200)), null)));
        List<Step> steps = new ArrayList<>(List.of(new ProcessStep("p", List.of()), store("a")));
        Request request = new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null, headers, null, null, accept,
                steps);
        assertEquals(List.of("zeta", "alpha"), List.copyOf(request.headers().keySet()));
        assertMapCopied(headers, request::headers, List.of(TEMPLATE));
        assertListCopied(accept, request::accept, new Accept(List.of(code(500)), null));
        assertListCopied(steps, request::steps, CALL);

        Map<String, Query> arguments = queriesByKey();
        Call call = new Call("t", arguments);
        assertMapCopied(arguments, call::arguments, QUERY);

        List<String> parameters = new ArrayList<>(KEYS);
        Request withParameters = new Request(ID, parameters, Method.GET, TEMPLATE, null, null, null, Map.of(), null, null,
                List.of(), List.of());
        assertListCopied(parameters, withParameters::parameters, OTHER);

        Map<String, Query> variables = queriesByKey();
        List<Step> itemSteps = new ArrayList<>(List.of(store("b"), new ProcessStep("p", List.of())));
        Items items = new Items(QUERY, QUERY, variables, itemSteps);
        assertMapCopied(variables, items::variables, QUERY);
        assertListCopied(itemSteps, items::steps, CALL);

        Map<String, Value> state = valuesByKey(TEMPLATE);
        StoreStep store = new StoreStep(TEMPLATE, state);
        assertMapCopied(state, store::state, SETTING);

        List<Step> eachSteps = new ArrayList<>(List.of(new ProcessStep("p", List.of()), CALL));
        Each each = new Each(QUERY, eachSteps);
        assertListCopied(eachSteps, each::steps, store("c"));

        List<String> yields = new ArrayList<>(KEYS);
        ProcessStep process = new ProcessStep("p", yields);
        assertListCopied(yields, process::yields, OTHER);

        Map<String, List<Value>> feedHeaders = ordered(entry("zeta", List.of(TEMPLATE)), entry("alpha", List.of(SETTING)));
        List<Accept> feedAccept = new ArrayList<>(List.of(new Accept(List.of(code(404)), null)));
        List<Step> feedSteps = new ArrayList<>(List.of(store("d"), CALL));
        Feed feed = new Feed(ID, List.of(), TEMPLATE, null, null, null, feedHeaders, null, feedAccept, START, feedSteps,
                NEXT, null, List.of(), null);
        assertEquals(List.of("zeta", "alpha"), List.copyOf(feed.headers().keySet()));
        assertMapCopied(feedHeaders, feed::headers, List.of(TEMPLATE));
        assertListCopied(feedAccept, feed::accept, new Accept(List.of(code(500)), null));
        assertListCopied(feedSteps, feed::steps, CALL);
    }

    @Test
    void theAnswersBodiesAndQueriesHoldCopiesInTheOrderGiven() {
        List<StatusRange> codes = new ArrayList<>(List.of(code(404), new StatusRange(200, 206)));
        Accept accept = new Accept(codes, null);
        assertEquals(List.of(code(404), new StatusRange(200, 206)), accept.codes());
        assertListCopied(codes, accept::codes, code(500));

        List<String> values = new ArrayList<>(KEYS);
        AcceptWhen when = new AcceptWhen(QUERY, values);
        assertListCopied(values, when::values, OTHER);

        List<Part> parts = new ArrayList<>(List.of(new Part("b", null, TEMPLATE, null), new Part("a", TEMPLATE, SETTING, "UTF-8")));
        Multipart multipart = new Multipart(parts);
        assertListCopied(parts, multipart::parts, new Part("c", null, TEMPLATE, null));

        Map<String, String> bindings = ordered(entry("zeta", "z"), entry("alpha", "a"), entry("mid", "m"));
        LanguageQuery query = new LanguageQuery(Models.JQ, ".", null, bindings);
        assertMapCopied(bindings, query::bindings, OTHER);
    }

    @Test
    void anOptionalPartMayBeNull() {
        Specification specification = new Specification(ID, NAME, Map.of(), TOPIC, Map.of(), null, List.of(), Map.of(), ID);
        assertNull(specification.certificate());
        Request request = new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null, Map.of(), null, null, List.of(),
                List.of());
        assertNull(request.body());
        assertNull(request.retry());
        assertNull(new Accept(List.of(code(200)), null).when());
        Part part = new Part(NAME, null, TEMPLATE, null);
        assertNull(part.file());
        assertNull(part.charset());
        assertNull(new LanguageQuery(Models.JQ, ".", null, Map.of()).input());
        Feed feed = new Feed(ID, List.of(), TEMPLATE, null, null, null, Map.of(), null, List.of(), START, List.of(), NEXT,
                null, List.of(), null);
        assertNull(feed.login());
        assertNull(feed.retry());
        assertNull(feed.stop());
        assertNull(feed.startRequest());
        assertNull(START.url());
        assertNull(START.query());
        assertNull(Start.get("page", TEMPLATE, QUERY).value());
    }

    @Test
    void everyFunctionAndStepHasItsKind() {
        assertEquals("Request", new Request(ID, List.of(), Method.GET, TEMPLATE, null, null, null, Map.of(), null, null,
                List.of(), List.of()).kind());
        assertEquals("Feed", feed(ID).kind());
        assertEquals("Call", CALL.kind());
        assertEquals("Items", new Items(QUERY, QUERY, Map.of(), List.of()).kind());
        assertEquals("Store", store("s").kind());
        assertEquals("Each", new Each(QUERY, List.of()).kind());
        assertEquals("Process", new ProcessStep("p", List.of()).kind());
    }

    // the list a record was given is copied: a later change to it does not show, and the copy cannot be changed
    private static <T> void assertListCopied(List<T> source, Supplier<List<T>> accessor, T added) {
        List<T> before = List.copyOf(source);
        assertEquals(before, accessor.get());
        source.add(added);
        List<T> copy = accessor.get();
        assertEquals(before, copy);
        assertThrows(UnsupportedOperationException.class, () -> copy.add(added));
    }

    // the map a record was given is copied, in its order: a later change to it does not show, and the copy cannot be
    // changed
    private static <V> void assertMapCopied(Map<String, V> source, Supplier<Map<String, V>> accessor, V added) {
        Map<String, V> before = new LinkedHashMap<>(source);
        assertEquals(before, accessor.get());
        assertEquals(List.copyOf(before.keySet()), List.copyOf(accessor.get().keySet()));
        source.put("added", added);
        Map<String, V> copy = accessor.get();
        assertEquals(before, copy);
        assertThrows(UnsupportedOperationException.class, () -> copy.put("added", added));
    }

    private static Map<String, Value> valuesByKey(Value value) {
        Map<String, Value> map = new LinkedHashMap<>();
        KEYS.forEach(key -> map.put(key, value));
        return map;
    }

    private static Map<String, Query> queriesByKey() {
        Map<String, Query> map = new LinkedHashMap<>();
        KEYS.forEach(key -> map.put(key, QUERY));
        return map;
    }

    private static Login login(String id) {
        return new OAuthLogin(id, TEMPLATE, TEMPLATE, new ClientProof(ClientProof.Kind.CERTIFICATE, "bundle"), OAuthGrant.JWT_BEARER, null, null, null, null, null, List.of(), Map.of(), Audience.ISSUER, null, null,
                List.of());
    }

    private static Feed feed(String id) {
        return new Feed(id, List.of(), TEMPLATE, null, null, null, Map.of(), null, List.of(), START, List.of(CALL), NEXT,
                null, List.of(), null);
    }

    private static <T> List<T> listOfNull() {
        List<T> list = new ArrayList<>();
        list.add(null);
        return list;
    }

    private static <V> Map<String, V> mapOfNull() {
        Map<String, V> map = new LinkedHashMap<>();
        map.put("key", null);
        return map;
    }
}
