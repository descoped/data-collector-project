package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Cursor;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.IsTrue;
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
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.UnaryOperator;

/**
 * Faults put into a valid model of a specification, one place at a time: a seeded generator of faulty models for the
 * test that the compile of the model and today's path give the same diagnostics. A fault is of one kind, and is put at
 * one site of its kind: the n-th value, query, request, items step, store, each split or paginate of the model, in
 * the order of the model. Each kind has faults of its own: a text that does not compile, a query that does not
 * compile or goes past a limit, a request that goes past a limit, a name that is reserved, and so on.
 */
final class ModelFaults {

    /**
     * The kinds of sites a fault is put at.
     */
    enum Kind {
        VALUE, QUERY, REQUEST, ITEMS, STORE, EACH, PAGINATE, SPECIFICATION
    }

    // texts with an expression that does not compile: unterminated, empty, not JEXL, a quote never closed
    private static final List<String> BAD_TEXTS = List.of("from=${", "${}", "a ${a +} b", "${'x}", "${ }",
            "x${1 2}", "${a}${b +}");
    private static final List<String> BAD_EXPRESSIONS = List.of("a +", "1 2", "(", "a.b(");

    private final Random random;
    private final Kind kind;
    private final int target;
    private int count;

    private ModelFaults(Random random, Kind kind, int target) {
        this.random = random;
        this.kind = kind;
        this.target = target;
    }

    /**
     * How many sites of a kind a model has.
     *
     * @param model the model
     * @param kind  the kind
     * @return the number
     */
    static int sites(Specification model, Kind kind) {
        ModelFaults counting = new ModelFaults(new Random(0), kind, -1);
        counting.specification(model);
        return counting.count;
    }

    /**
     * A model with one fault at a site.
     *
     * @param model  the model
     * @param kind   the kind of site
     * @param site   the index of the site among those of its kind
     * @param random chooses the fault
     * @return the faulty model
     */
    static Specification fault(Specification model, Kind kind, int site, Random random) {
        return new ModelFaults(random, kind, site).specification(model);
    }

    // whether the next site of a kind is the one the fault is put at
    private boolean at(Kind siteKind) {
        if (siteKind != kind) {
            return false;
        }
        return count++ == target;
    }

    private <T> T pick(List<T> choices) {
        return choices.get(random.nextInt(choices.size()));
    }

    private Specification specification(Specification model) {
        Map<String, List<Value>> headers = headers(model.headers());
        Map<String, Value> variables = new LinkedHashMap<>();
        model.variables().forEach((name, value) -> variables.put(name, value == null ? null : value(value)));
        List<JwtIdentity> identities = new ArrayList<>(model.identities().stream().map(this::identity).toList());
        Map<String, Function> functions = new LinkedHashMap<>();
        model.functions().forEach((id, function) -> functions.put(id, function(function)));
        if (at(Kind.SPECIFICATION)) {
            specificationFault(headers, variables, identities, functions);
        }
        return new Specification(model.id(), model.name(), model.topic(), model.entryLimit(), headers, variables,
                model.certificate(), identities, functions, model.start());
    }

    // a header or a variable that does not compile, an identity with a reserved claim, a function nothing reaches with
    // a wrong URL, or a call of a function the specification does not have
    private void specificationFault(Map<String, List<Value>> headers, Map<String, Value> variables,
                                    List<JwtIdentity> identities, Map<String, Function> functions) {
        Template bad = new Template(pick(BAD_TEXTS));
        switch (random.nextInt(5)) {
            case 0 -> headers.put("X-Fault", List.of(new Template("ok"), bad));
            case 1 -> variables.put("fault", new Expression(pick(BAD_EXPRESSIONS)));
            case 2 -> identities.add(new JwtIdentity("faulty", "bundle", new Template("issuer"),
                    new Template("audience"), new Template("scope"), new Template("60"),
                    Map.of(pick(List.of("issuer", "audience", "scope", "timeToLiveInSeconds")), new Template("x"))));
            case 3 -> functions.put("unreached", new Request("unreached", Method.GET, bad, Map.of(), null, null,
                    List.of(), List.of()));
            default -> {
                String first = functions.keySet().iterator().next();
                if (functions.get(first) instanceof Request request) {
                    List<Step> steps = new ArrayList<>(request.steps());
                    steps.add(new Call("missing", Map.of(), List.of()));
                    functions.put(first, withSteps(request, steps));
                } else {
                    variables.put("fault", new Template(pick(BAD_TEXTS)));
                }
            }
        }
    }

    private JwtIdentity identity(JwtIdentity identity) {
        Map<String, Value> claims = new LinkedHashMap<>();
        identity.claims().forEach((name, value) -> claims.put(name, value(value)));
        return new JwtIdentity(identity.id(), identity.bundle(), value(identity.issuer()), identity.audience(),
                identity.scope(), value(identity.timeToLive()), claims);
    }

    private Map<String, List<Value>> headers(Map<String, List<Value>> headers) {
        Map<String, List<Value>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> copy.put(name, values.stream().map(this::value).toList()));
        return copy;
    }

    private Value value(Value value) {
        if (value == null || !at(Kind.VALUE)) {
            return value;
        }
        return random.nextBoolean() ? new Template(pick(BAD_TEXTS)) : new Expression(pick(BAD_EXPRESSIONS));
    }

    private Function function(Function function) {
        return switch (function) {
            case Request request -> request(request);
            case Paginate paginate -> paginate(paginate);
        };
    }

    private Request request(Request request) {
        Value url = value(request.url());
        Map<String, List<Value>> headers = headers(request.headers());
        RequestBody body = body(request.body());
        List<Accept> accept = new ArrayList<>(request.accept().stream().map(this::accept).toList());
        List<Step> steps = steps(request.steps());
        Request copy = new Request(request.id(), request.method(), url, headers, body, request.retry(), accept, steps);
        return at(Kind.REQUEST) ? requestFault(copy) : copy;
    }

    // a body where none is sent, a retry where none is taken, a retry too long, an unknown charset, an unknown status,
    // or a when query that does not compile, which today's path reports once for each code and value
    private Request requestFault(Request request) {
        List<Accept> accept = new ArrayList<>(request.accept());
        Request faulty = switch (random.nextInt(6)) {
            case 0 -> new Request(request.id(), Method.GET, request.url(), request.headers(),
                    new Text(new Template(pick(BAD_TEXTS)), null), null, accept, request.steps());
            case 1 -> new Request(request.id(), Method.POST, request.url(), request.headers(), request.body(),
                    new Retry(503, Duration.ofSeconds(1)), accept, request.steps());
            case 2 -> new Request(request.id(), Method.GET, request.url(), request.headers(), null,
                    new Retry(503, Duration.ofSeconds(1L << 40)), accept, request.steps());
            case 3 -> new Request(request.id(), Method.POST, request.url(), request.headers(),
                    new Multipart(List.of(new Part("file", null, new Template("x"), "no-such-charset"))), null,
                    accept, request.steps());
            default -> request;
        };
        if (faulty == request) {
            accept.add(random.nextBoolean()
                    ? new Accept(List.of(new StatusRange(150, 160)), null)
                    : new Accept(List.of(new StatusRange(200, 204)), new AcceptWhen(badQuery(), List.of("a", "b"))));
            return new Request(request.id(), request.method(), request.url(), request.headers(), request.body(),
                    request.retry(), accept, request.steps());
        }
        return faulty;
    }

    private RequestBody body(RequestBody body) {
        return switch (body) {
            case Text text -> new Text(value(text.value()), text.sign());
            case Form form -> new Form(value(form.value()), form.sign());
            case null, default -> body;
        };
    }

    private Accept accept(Accept accept) {
        return accept.when() == null ? accept
                : new Accept(accept.codes(), new AcceptWhen(query(accept.when().query()), accept.when().values()));
    }

    private Paginate paginate(Paginate paginate) {
        Call page = call(paginate.page());
        Paginate copy = new Paginate(paginate.id(), paginate.cursor(), paginate.until(), paginate.readAhead(),
                paginate.keepPages(), page);
        if (!at(Kind.PAGINATE)) {
            return copy;
        }
        return switch (random.nextInt(3)) {
            case 0 -> new Paginate(copy.id(), new Cursor(copy.cursor().alias(), "if"),
                    copy.until(), copy.readAhead(), copy.keepPages(), page);
            case 1 -> new Paginate(copy.id(), copy.cursor(), new IsTrue(new Expression(pick(BAD_EXPRESSIONS))),
                    copy.readAhead(), copy.keepPages(), page);
            default -> new Paginate(copy.id(), copy.cursor(), new IsNull("${"), copy.readAhead(), copy.keepPages(),
                    page);
        };
    }

    private List<Step> steps(List<Step> steps) {
        List<Step> copy = new ArrayList<>(steps.stream().map(this::step).toList());
        if (at(Kind.EACH)) {
            // an each whose split has a binding, which no variable of the run reaches
            copy.add(new Each(new LanguageQuery("jq", ".list[]", null, Map.of("value", "variable")), List.of()));
        }
        return copy;
    }

    private Step step(Step step) {
        return switch (step) {
            case Items items -> items(items);
            case Next next -> new Next(next.name(), query(next.query()));
            case Call call -> call(call);
            case Store store -> store(store);
            case Each each -> new Each(query(each.split()), steps(each.steps()));
            default -> step;
        };
    }

    private Items items(Items items) {
        Query split = query(items.split());
        Query key = query(items.key());
        Map<String, Query> variables = new LinkedHashMap<>();
        items.variables().forEach((name, query) -> variables.put(name, query(query)));
        List<Step> steps = steps(items.steps());
        if (at(Kind.ITEMS)) {
            variables.put("position", new LanguageQuery("jq", ".id", null, Map.of()));
        }
        return new Items(split, key, variables, steps);
    }

    private Call call(Call call) {
        Map<String, Query> arguments = new LinkedHashMap<>();
        call.arguments().forEach((name, query) -> arguments.put(name, query(query)));
        return new Call(call.target(), arguments, call.require());
    }

    private Store store(Store store) {
        Value key = value(store.key());
        Map<String, Value> state = new LinkedHashMap<>();
        store.state().forEach((name, value) -> state.put(name, value(value)));
        if (at(Kind.STORE)) {
            state.put(random.nextBoolean() ? "${a" : "${}", new Template("value"));
        }
        return new Store(key, state);
    }

    private Query query(Query query) {
        return at(Kind.QUERY) ? badQuery() : query;
    }

    // a query that does not compile, or that goes past a limit of dc
    private Query badQuery() {
        LanguageQuery input = new LanguageQuery("jq", ".text", null, Map.of());
        return pick(List.<UnaryOperator<Query>>of(
                _ -> new LanguageQuery("jq", "][", null, Map.of()),
                _ -> new LanguageQuery("jq", ".a == \"${x}\"", null, Map.of()),
                _ -> new LanguageQuery("jq", ".a", null, Map.of("1x", "v")),
                _ -> new LanguageQuery("xpath", "//[", null, Map.of()),
                _ -> new LanguageQuery("xpath", "/a[@b='${x}']", null, Map.of()),
                _ -> new LanguageQuery("regex", "(", input, Map.of()),
                _ -> new Eval(input, "text", new Expression(pick(BAD_EXPRESSIONS))),
                _ -> new LanguageQuery("jsonpath", "$.a", null, Map.of()),
                _ -> new LanguageQuery("jq", ".a", input, Map.of()),
                _ -> new LanguageQuery("regex", "a(b)", null, Map.of()),
                _ -> new LanguageQuery("regex", "a(b)", input, Map.of("v", "w")),
                _ -> new LanguageQuery("regex", "[", new LanguageQuery("jq", "][", null, Map.of()), Map.of())))
                .apply(null);
    }

    private static Request withSteps(Request request, List<Step> steps) {
        return new Request(request.id(), request.method(), request.url(), request.headers(), request.body(),
                request.retry(), request.accept(), steps);
    }
}
