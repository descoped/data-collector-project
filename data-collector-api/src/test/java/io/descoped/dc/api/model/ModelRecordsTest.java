package io.descoped.dc.api.model;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

// the records refuse a missing required part, a blank name and a number out of range, hold unmodifiable copies of
// their lists and maps in the order given, and hold null where a part is optional
class ModelRecordsTest {

    private static final String ID = "id";
    private static final String NAME = "name";
    private static final String OTHER = "other";
    private static final Template TEMPLATE = new Template("text");
    private static final Expression EXPRESSION = new Expression("expression");
    private static final LanguageQuery QUERY = jq(".");
    private static final Call CALL = call("target");
    private static final Start START = Start.of("page", new Literal(1L));
    private static final Next NEXT = new Next("page", jq(".next"));
    private static final Sign SIGN = new Sign("identity", "bind");
    private static final Duration SECOND = Duration.ofSeconds(1);
    // keys out of alphabetical order, so a sorted copy would show
    private static final List<String> KEYS = List.of("zeta", "alpha", "mid");

    @Test
    void theRootRefusesAMissingPart() {
        Map<String, Function> functions = Map.of();
        assertThrows(NullPointerException.class, () -> new Specification(null, NAME, "t", Map.of(), Map.of(), null, List.of(), List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, null, "t", Map.of(), Map.of(), null, List.of(), List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, null, Map.of(), Map.of(), null, List.of(), List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, "t", null, Map.of(), null, List.of(), List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, "t", Map.of(), null, null, List.of(), List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, "t", Map.of(), Map.of(), null, null, List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, "t", Map.of(), Map.of(), null, List.of(), List.of(), null, ID));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, "t", Map.of(), Map.of(), null, List.of(), List.of(), functions, null));
        assertThrows(NullPointerException.class, () -> new Specification(ID, NAME, "t", ordered(entry("h", listOfNull())), Map.of(), null, List.of(), List.of(), functions, ID));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(null, "b", TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, Map.of()));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, null, TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, Map.of()));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, "b", null, TEMPLATE, TEMPLATE, TEMPLATE, Map.of()));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, "b", TEMPLATE, null, TEMPLATE, TEMPLATE, Map.of()));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, "b", TEMPLATE, TEMPLATE, null, TEMPLATE, Map.of()));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, "b", TEMPLATE, TEMPLATE, TEMPLATE, null, Map.of()));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, "b", TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, null));
        assertThrows(NullPointerException.class, () -> new JwtIdentity(ID, "b", TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, mapOfNull()));
    }

    @Test
    void theFunctionsRefuseAMissingPart() {
        assertThrows(NullPointerException.class, () -> new Request(null, Method.GET, TEMPLATE, null, Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, null, TEMPLATE, null, Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, Method.GET, null, null, Map.of(), null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, Method.GET, TEMPLATE, null, null, null, null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, Method.GET, TEMPLATE, null, Map.of(), null, null, null, List.of()));
        assertThrows(NullPointerException.class, () -> new Request(ID, Method.GET, TEMPLATE, null, Map.of(), null, null, List.of(), null));
        assertThrows(NullPointerException.class, () -> new Request(ID, Method.GET, TEMPLATE, null, Map.of(), null, null, List.of(), listOfNull()));
        assertThrows(NullPointerException.class, () -> new Feed(null, TEMPLATE, null, Map.of(), null, List.of(), START, List.of(), NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, null, null, Map.of(), null, List.of(), START, List.of(), NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, TEMPLATE, null, null, null, List.of(), START, List.of(), NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, TEMPLATE, null, Map.of(), null, null, START, List.of(), NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, TEMPLATE, null, Map.of(), null, List.of(), null, List.of(), NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, TEMPLATE, null, Map.of(), null, List.of(), START, null, NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, TEMPLATE, null, Map.of(), null, List.of(), START, listOfNull(), NEXT, null));
        assertThrows(NullPointerException.class, () -> new Feed(ID, TEMPLATE, null, Map.of(), null, List.of(), START, List.of(), null, null));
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
        assertThrows(NullPointerException.class, () -> new Call(null, Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Call("t", null, List.of()));
        assertThrows(NullPointerException.class, () -> new Call("t", Map.of(), null));
        assertThrows(NullPointerException.class, () -> new Call("t", mapOfNull(), List.of()));
        assertThrows(NullPointerException.class, () -> new Items(null, QUERY, Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Items(QUERY, null, Map.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new Items(QUERY, QUERY, null, List.of()));
        assertThrows(NullPointerException.class, () -> new Items(QUERY, QUERY, Map.of(), null));
        assertThrows(NullPointerException.class, () -> new Store(null, Map.of()));
        assertThrows(NullPointerException.class, () -> new Store(TEMPLATE, null));
        assertThrows(NullPointerException.class, () -> new Store(TEMPLATE, mapOfNull()));
        assertThrows(NullPointerException.class, () -> new Next(null, QUERY));
        assertThrows(NullPointerException.class, () -> new Next(NAME, null));
        assertThrows(NullPointerException.class, () -> new Each(null, List.of()));
        assertThrows(NullPointerException.class, () -> new Each(QUERY, null));
        assertThrows(NullPointerException.class, () -> new ProcessStep(null, List.of()));
        assertThrows(NullPointerException.class, () -> new ProcessStep("p", null));
        assertThrows(NullPointerException.class, () -> new ProcessStep("p", listOfNull()));
    }

    @Test
    void theValuesAnswersAndBodiesRefuseAMissingPart() {
        assertThrows(NullPointerException.class, () -> new Template(null));
        assertThrows(NullPointerException.class, () -> new Expression(null));
        assertThrows(NullPointerException.class, () -> new Literal(null));
        assertThrows(NullPointerException.class, () -> new Accept(null, null));
        assertThrows(NullPointerException.class, () -> new Accept(listOfNull(), null));
        assertThrows(NullPointerException.class, () -> new AcceptWhen(null, List.of("v")));
        assertThrows(NullPointerException.class, () -> new AcceptWhen(QUERY, null));
        assertThrows(NullPointerException.class, () -> new Retry(500, null));
        assertThrows(NullPointerException.class, () -> new Text(null, SIGN));
        assertThrows(NullPointerException.class, () -> new Form(null, SIGN));
        assertThrows(NullPointerException.class, () -> new Multipart(null));
        assertThrows(NullPointerException.class, () -> new Multipart(listOfNull()));
        assertThrows(NullPointerException.class, () -> new Part(null, null, TEMPLATE, null));
        assertThrows(NullPointerException.class, () -> new Part(NAME, null, null, null));
        assertThrows(NullPointerException.class, () -> new Sign(null, "b"));
        assertThrows(NullPointerException.class, () -> new Sign("i", null));
    }

    @Test
    void theQueriesRefuseAMissingPart() {
        assertThrows(NullPointerException.class, () -> new LanguageQuery(null, ".", null, Map.of()));
        assertThrows(NullPointerException.class, () -> new LanguageQuery(Models.JQ, null, null, Map.of()));
        assertThrows(NullPointerException.class, () -> new LanguageQuery(Models.JQ, ".", null, null));
        assertThrows(NullPointerException.class, () -> new LanguageQuery(Models.JQ, ".", null, mapOfNull()));
        assertThrows(NullPointerException.class, () -> new Eval(null, null, null));
        assertThrows(NullPointerException.class, () -> new StreamItems(null));
    }

    @Test
    void aNameOrAnIdIsNotBlank() {
        assertThrows(IllegalArgumentException.class, () -> new Specification(" ", NAME, "t", Map.of(), Map.of(), null, List.of(), List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, "", Map.of(), Map.of(), null, List.of(), List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, "t", Map.of(), Map.of(), " ", List.of(), List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, "t", Map.of(), ordered(entry(" ", TEMPLATE)), null, List.of(), List.of(), Map.of(), ID));
        assertThrows(IllegalArgumentException.class, () -> new Request("", Method.GET, TEMPLATE, null, Map.of(), null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Request(ID, Method.GET, TEMPLATE, null, ordered(entry("", List.of(TEMPLATE))), null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Feed(" ", TEMPLATE, null, Map.of(), null, List.of(), START, List.of(), NEXT, null));
        assertThrows(IllegalArgumentException.class, () -> new Feed(ID, TEMPLATE, " ", Map.of(), null, List.of(), START, List.of(), NEXT, null));
        assertThrows(IllegalArgumentException.class, () -> Start.of(" ", TEMPLATE));
        assertThrows(IllegalArgumentException.class, () -> new Call(" ", Map.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Call("t", Map.of(), List.of(" ")));
        assertThrows(IllegalArgumentException.class, () -> new Next("", QUERY));
        assertThrows(IllegalArgumentException.class, () -> new ProcessStep("p", List.of("")));
        assertThrows(IllegalArgumentException.class, () -> new Sign("i", " "));
        assertThrows(IllegalArgumentException.class, () -> new Part(NAME, null, TEMPLATE, " "));
        assertThrows(IllegalArgumentException.class, () -> new Eval(QUERY, " ", EXPRESSION));
        assertThrows(IllegalArgumentException.class, () -> new LanguageQuery(" ", ".", null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new LanguageQuery(Models.JQ, ".", null, ordered(entry("a", " "))));
        assertThrows(IllegalArgumentException.class, () -> new JwtIdentity(ID, " ", TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, Map.of()));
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
        assertThrows(IllegalArgumentException.class, () -> new Retry(404, Duration.ofSeconds(-1)));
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

    @Test
    void anInputAndItsNameGoTogether() {
        assertThrows(IllegalArgumentException.class, () -> new Eval(QUERY, null, EXPRESSION));
        assertThrows(IllegalArgumentException.class, () -> new Eval(null, NAME, EXPRESSION));
        assertEquals(NAME, new Eval(QUERY, NAME, EXPRESSION).bind());
    }

    @Test
    void aHeaderHasAValue() {
        Map<String, List<Value>> empty = ordered(entry("accept", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Request(ID, Method.GET, TEMPLATE, null, empty, null, null, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, "t", empty, Map.of(), null, List.of(), List.of(), Map.of(), "f"));
    }

    @Test
    void aFunctionIsUnderItsOwnId() {
        Map<String, Function> functions = ordered(entry(OTHER, feed(ID)));
        assertThrows(IllegalArgumentException.class, () -> new Specification(ID, NAME, "t", Map.of(), Map.of(), null, List.of(), List.of(), functions, ID));
    }

    @Test
    void theRootHoldsCopiesInTheOrderGiven() {
        Map<String, List<Value>> headers = ordered(entry("zeta", new ArrayList<>(List.of(TEMPLATE, EXPRESSION))), entry("alpha", new ArrayList<>(List.of(TEMPLATE))));
        Map<String, Value> variables = valuesByKey(EXPRESSION);
        variables.put("unset", null);
        List<JwtIdentity> identities = new ArrayList<>(List.of(identity("b"), identity("a")));
        Map<String, Function> functions = Models.functions(feed("zeta"), feed("alpha"));
        Specification specification = new Specification(ID, NAME, "t", headers, variables, null, identities, List.of(), functions, "zeta");

        assertEquals(List.of("zeta", "alpha"), List.copyOf(specification.headers().keySet()));
        assertMapCopied(headers, specification::headers, List.of());
        // each list of values is copied too
        headers.get("zeta").add(TEMPLATE);
        assertEquals(List.of(TEMPLATE, EXPRESSION), specification.headers().get("zeta"));
        assertThrows(UnsupportedOperationException.class, () -> specification.headers().get("zeta").add(TEMPLATE));
        assertTrue(specification.variables().containsKey("unset"));
        assertNull(specification.variables().get("unset"));
        assertMapCopied(variables, specification::variables, TEMPLATE);
        assertListCopied(identities, specification::identities, identity("c"));
        assertMapCopied(functions, specification::functions, feed("added"));
        JwtIdentity identity = new JwtIdentity(ID, "b", TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, valuesByKey(TEMPLATE));
        assertMapCopied(valuesByKey(TEMPLATE), identity::claims, EXPRESSION);
    }

    @Test
    void theFunctionsAndStepsHoldCopiesInTheOrderGiven() {
        Map<String, List<Value>> headers = ordered(entry("zeta", List.of(TEMPLATE)), entry("alpha", List.of(EXPRESSION)));
        List<Accept> accept = new ArrayList<>(List.of(new Accept(List.of(code(404)), null), new Accept(List.of(code(200)), null)));
        List<Step> steps = new ArrayList<>(List.of(new ProcessStep("p", List.of()), store("a")));
        Request request = new Request(ID, Method.GET, TEMPLATE, null, headers, null, null, accept, steps);
        assertEquals(List.of("zeta", "alpha"), List.copyOf(request.headers().keySet()));
        assertMapCopied(headers, request::headers, List.of(TEMPLATE));
        assertListCopied(accept, request::accept, new Accept(List.of(code(500)), null));
        assertListCopied(steps, request::steps, CALL);

        Map<String, Query> arguments = queriesByKey();
        List<String> require = new ArrayList<>(KEYS);
        Call call = new Call("t", arguments, require);
        assertMapCopied(arguments, call::arguments, QUERY);
        assertListCopied(require, call::require, OTHER);

        Map<String, Query> variables = queriesByKey();
        List<Step> itemSteps = new ArrayList<>(List.of(store("b"), new ProcessStep("p", List.of())));
        Items items = new Items(QUERY, QUERY, variables, itemSteps);
        assertMapCopied(variables, items::variables, QUERY);
        assertListCopied(itemSteps, items::steps, CALL);

        Map<String, Value> state = valuesByKey(TEMPLATE);
        Store store = new Store(TEMPLATE, state);
        assertMapCopied(state, store::state, EXPRESSION);

        List<Step> eachSteps = new ArrayList<>(List.of(new ProcessStep("p", List.of()), CALL));
        Each each = new Each(QUERY, eachSteps);
        assertListCopied(eachSteps, each::steps, store("c"));

        List<String> yields = new ArrayList<>(KEYS);
        ProcessStep process = new ProcessStep("p", yields);
        assertListCopied(yields, process::yields, OTHER);

        Map<String, List<Value>> feedHeaders = ordered(entry("zeta", List.of(TEMPLATE)), entry("alpha", List.of(EXPRESSION)));
        List<Accept> feedAccept = new ArrayList<>(List.of(new Accept(List.of(code(404)), null)));
        List<Step> feedSteps = new ArrayList<>(List.of(store("d"), CALL));
        Feed feed = new Feed(ID, TEMPLATE, null, feedHeaders, null, feedAccept, START, feedSteps, NEXT, null);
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

        List<Part> parts = new ArrayList<>(List.of(new Part("b", null, TEMPLATE, null), new Part("a", TEMPLATE, EXPRESSION, "UTF-8")));
        Multipart multipart = new Multipart(parts);
        assertListCopied(parts, multipart::parts, new Part("c", null, TEMPLATE, null));

        Map<String, String> bindings = ordered(entry("zeta", "z"), entry("alpha", "a"), entry("mid", "m"));
        LanguageQuery query = new LanguageQuery(Models.JQ, ".", null, bindings);
        assertMapCopied(bindings, query::bindings, OTHER);
    }

    @Test
    void anOptionalPartMayBeNull() {
        Specification specification = new Specification(ID, NAME, "t", Map.of(), Map.of(), null, List.of(), List.of(), Map.of(), ID);
        assertNull(specification.certificate());
        Request request = new Request(ID, Method.GET, TEMPLATE, null, Map.of(), null, null, List.of(), List.of());
        assertNull(request.body());
        assertNull(request.retry());
        assertNull(new Accept(List.of(code(200)), null).when());
        assertNull(new Text(TEMPLATE, null).sign());
        assertNull(new Form(TEMPLATE, null).sign());
        Part part = new Part(NAME, null, TEMPLATE, null);
        assertNull(part.file());
        assertNull(part.charset());
        Eval eval = new Eval(null, null, EXPRESSION);
        assertNull(eval.input());
        assertNull(eval.bind());
        assertNull(new LanguageQuery(Models.JQ, ".", null, Map.of()).input());
        Feed feed = new Feed(ID, TEMPLATE, null, Map.of(), null, List.of(), START, List.of(), NEXT, null);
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
        assertEquals("Request", new Request(ID, Method.GET, TEMPLATE, null, Map.of(), null, null, List.of(), List.of()).kind());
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
        assertEquals(before, accessor.get());
        assertThrows(UnsupportedOperationException.class, () -> accessor.get().add(added));
    }

    // the map a record was given is copied, in its order: a later change to it does not show, and the copy cannot be
    // changed
    private static <V> void assertMapCopied(Map<String, V> source, Supplier<Map<String, V>> accessor, V added) {
        Map<String, V> before = new LinkedHashMap<>(source);
        assertEquals(before, accessor.get());
        assertEquals(List.copyOf(before.keySet()), List.copyOf(accessor.get().keySet()));
        source.put("added", added);
        assertEquals(before, accessor.get());
        assertThrows(UnsupportedOperationException.class, () -> accessor.get().put("added", added));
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

    private static JwtIdentity identity(String id) {
        return new JwtIdentity(id, "bundle", TEMPLATE, TEMPLATE, TEMPLATE, TEMPLATE, Map.of());
    }

    private static Feed feed(String id) {
        return new Feed(id, TEMPLATE, null, Map.of(), null, List.of(), START, List.of(CALL), NEXT, null);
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
