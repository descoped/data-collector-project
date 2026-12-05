package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Console;
import io.descoped.dc.api.model.Cursor;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.IsTrue;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTemplate;
import io.descoped.dc.core.el.ExpressionScope;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks that every variable a run reads is set where it is read, on every call path from the start function: what
 * the engine would fail on in the middle of a run, found before it runs ({@link VariableCodes}). It runs on a model
 * the checks, the limits and the compile of the texts found no error in, and follows the call paths as
 * {@code ModelChecks} does, each function at every place that calls it, without recursion.
 * <p>
 * Who sets a variable is what the engine does:
 * <ul>
 *   <li>the run: every variable of the specification (one written after the one that reads it is its text as
 *       written) and every variable given to the worker;</li>
 *   <li>a paginate: its page sees the cursor's alias, and a page after the first the {@code next} values of the page
 *       before it; its call's arguments are read from the response before the page, which the first page of a
 *       paginate that is the start function does not have;</li>
 *   <li>a call: its arguments, in order, each seeing those before it; the called function sees its caller's
 *       variables and gives nothing back;</li>
 *   <li>a request function: its {@code next} values, read at its items or at its first {@code next}, for the steps
 *       after that; an item: its {@code position} and its {@code var} lines;</li>
 *   <li>a {@code process} step: anything, so no read after it on its path is a finding;</li>
 *   <li>a login, which runs apart from the request that uses it: it sees only the run's variables; a request of a
 *       login sees the {@code next} values of the requests before it, a {@code next} and an {@code expires} of a
 *       request those of its request before it too, and the login's headers all of them. Each login a request
 *       reached from the start function uses is checked once, the specification's headers it sends too.</li>
 * </ul>
 * What a text reads is its JEXL variables ({@link CompiledTemplate#variables()}), less the bound names
 * ({@link ExpressionScope#boundNames(boolean)}); a binding, a {@code require} name and a cursor read their variable
 * by name. An {@code until} sees the {@code next} values of its page alone, without {@code ENV}.
 * <p>
 * A finding is reported once for its place and its variable, at the address of the part that holds what reads it,
 * with its field, as the compile of the texts gives them: in its function alone when one call path reaches the
 * function, else with the call path of the first path that does not set the variable; in a login at the login's
 * address. A finding about a header or a
 * variable of the specification has no address. A message names the variable and where it is read, never a value or
 * a text.
 */
final class ModelVariables {

    private static final String STEPS = "steps";
    private static final String POSITION = "position";
    private static final String ON_A_PATH = ", and a call path from the start function to it does not set it";
    private static final String IN_A_LOGIN = ", and a login sees only the run's variables (the specification's, the"
            + " worker's and ENV) and the next values of its requests before it";

    private final Specification model;
    private final TextTable table;
    private final Set<String> given;
    private final Set<String> bound = ExpressionScope.boundNames(true);
    private final Set<String> boundWithoutEnvironment = ExpressionScope.boundNames(false);
    private final Deque<Work> pending = new ArrayDeque<>();
    // how many call paths enter each function
    private final Map<String, Integer> paths = new HashMap<>();
    // the first finding of each place and variable
    private final Map<List<Object>, Finding> findings = new LinkedHashMap<>();
    // the logins the requests reached use
    private final Set<String> logins = new LinkedHashSet<>();
    // why a variable a text reads is not set: on a call path, or in a login
    private String notSet = ON_A_PATH;

    private ModelVariables(Specification model, TextTable table, Set<String> given) {
        this.model = model;
        this.table = table;
        this.given = given;
    }

    /**
     * Checks the variables a run of a model reads.
     *
     * @param model the model, which the checks, the limits and the compile of its texts found no error in
     * @param table its compiled texts
     * @param given the names of the variables given to the worker
     * @return the diagnostics, each an error
     */
    static List<Diagnostic> check(Specification model, TextTable table, Set<String> given) {
        ModelVariables variables = new ModelVariables(model, table, given);
        variables.specificationVariables();
        Set<String> run = new LinkedHashSet<>(model.variables().keySet());
        run.addAll(given);
        Function start = model.functions().get(model.start());
        variables.pending.push(new Enter(start, StepAddress.of(start.id()), new Scope(run, false, false)));
        variables.run();
        variables.notSet = IN_A_LOGIN;
        for (Login login : model.logins()) {
            if (variables.logins.contains(login.id())) {
                variables.login(login, new Scope(run, false, false));
            }
        }
        return variables.diagnostics();
    }

    private void run() {
        while (!pending.isEmpty()) {
            switch (pending.pop()) {
                case Enter enter -> enter(enter);
                case Block block -> {
                    List<Work> later = new ArrayList<>();
                    steps(block.steps(), block.at(), block.scope(), null, later);
                    pushAll(later);
                }
            }
        }
    }

    private void pushAll(List<Work> work) {
        for (int i = work.size() - 1; i >= 0; i--) {
            pending.push(work.get(i));
        }
    }

    // a variable of the specification reads the run's variables: all of the specification's, and the worker's; one
    // the worker gives is not evaluated, and a text without an expression is kept as it is
    private void specificationVariables() {
        Set<String> run = new LinkedHashSet<>(model.variables().keySet());
        run.addAll(given);
        model.variables().forEach((name, value) -> {
            CompiledExpression expression = table.compiledExpression(TextTable.text(value));
            if (given.contains(name) || expression == null || !expression.isExpression()) {
                return;
            }
            for (String variable : expression.variables()) {
                if (!bound.contains(variable) && !run.contains(variable)) {
                    unset(null, "variables[" + name + "]", variable, "The variable " + variable + " is read by the"
                            + " variable " + name + " of the specification, and it is neither a variable of the"
                            + " specification nor one given to the worker");
                }
            }
        });
    }

    private void enter(Enter enter) {
        paths.merge(enter.function().id(), 1, Integer::sum);
        switch (enter.function()) {
            case Request request -> request(request, enter.at(), enter.scope());
            case Paginate paginate -> paginate(paginate, enter.at(), enter.scope());
        }
    }

    // a request reads its variables, the specification's headers among them; its steps then read its response
    private void request(Request request, StepAddress at, Scope scope) {
        if (request.login() != null) {
            logins.add(request.login());
        }
        sending(request.url(), request.headers(), request.body(), request.accept(), at, scope,
                "the request " + request.id());
        List<Work> later = new ArrayList<>();
        steps(request.steps(), at, scope.withDocument(), request, later);
        pushAll(later);
    }

    // what a request sends, the specification's headers among them, and the when queries of its accepts
    private void sending(Value url, Map<String, List<Value>> headers, RequestBody body,
                         List<io.descoped.dc.api.model.Accept> accept, StepAddress at, Scope scope, String request) {
        template(url, at, "url", scope, "the URL of " + request);
        headers.forEach((name, values) -> {
            for (int i = 0; i < values.size(); i++) {
                template(values.get(i), at.part("headers").key(name).index(i), null, scope, "the header " + name);
            }
        });
        model.headers().forEach((name, values) -> {
            String field = "headers[" + name + "]";
            for (int i = 0; i < values.size(); i++) {
                template(values.get(i), null, values.size() == 1 ? field : field + "[" + i + "]", scope,
                        "the specification's header " + name + ", sent with " + request);
            }
        });
        switch (body) {
            case Text text -> body(text.value(), text.sign(), at.part("body"), scope);
            case Form form -> body(form.value(), form.sign(), at.part("body"), scope);
            case null, default -> {
                // no body, or parts sent as written
            }
        }
        for (int i = 0; i < accept.size(); i++) {
            if (accept.get(i).when() != null) {
                query(accept.get(i).when().query(), at.part("accept").index(i).part("when").part("query"), scope,
                        "the when of an accept");
            }
        }
    }

    // a login in the run's scope: each request with the next values of those before it, then the headers
    private void login(Login login, Scope run) {
        StepAddress at = StepAddress.login(login.id());
        String of = " of the login " + login.id();
        Scope scope = run;
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            sending(request.url(), request.headers(), request.body(), request.accept(), requestAt, scope,
                    "the request " + (i + 1) + of);
            for (int j = 0; j < request.next().size(); j++) {
                Next next = request.next().get(j);
                query(next.query(), requestAt.part("next").index(j).part("query"), scope, "the next " + next.name()
                        + of);
                scope = scope.with(next.name());
            }
            if (request.expires() != null) {
                query(request.expires(), requestAt.part("expires"), scope, "the expires" + of);
            }
        }
        Scope filled = scope;
        login.headers().forEach((name, values) -> {
            for (int i = 0; i < values.size(); i++) {
                template(values.get(i), at.part("headers").key(name).index(i), null, filled, "the header " + name
                        + of);
            }
        });
    }

    // a signed body: the identity's issuer and time to live over the request's variables, then the value with the
    // grant under its name
    private void body(Value value, Sign sign, StepAddress at, Scope scope) {
        Scope filled = scope;
        if (sign != null) {
            JwtIdentity identity = model.identities().stream().filter(each -> each.id().equals(sign.identity()))
                    .findFirst().orElse(null);
            if (identity != null) {
                String of = " of the identity " + identity.id();
                template(identity.issuer(), at.part("sign"), "issuer", scope, "the issuer" + of);
                template(identity.timeToLive(), at.part("sign"), "timeToLive", scope, "the time to live" + of);
            }
            filled = scope.with(sign.bind());
        }
        template(value, at, "value", filled, "the body");
    }

    // a paginate: its cursor is read when it starts; its page call on the first page and on every later page; the
    // function it calls with the variables both set
    private void paginate(Paginate paginate, StepAddress at, Scope scope) {
        Cursor cursor = paginate.cursor();
        if (!scope.has(cursor.variable())) {
            unset(at.part("cursor"), "variable", cursor.variable(), "The variable " + cursor.variable() + " is the"
                    + " cursor of the paginate " + paginate.id() + ", and a call path from the start function to it"
                    + " does not set it");
        }
        Call page = paginate.page();
        Function target = model.functions().get(page.target());
        List<String> nexts = target instanceof Request request ? nextNames(request) : List.of();
        until(paginate, at.part("until"), nexts);
        StepAddress pageAt = at.step("page", 0);
        Scope first = arguments(page, pageAt, scope.with(cursor.alias()), scope.document());
        Scope later = arguments(page, pageAt, scope.withAll(nexts).with(cursor.alias()), target instanceof Request);
        pending.push(new Enter(target, pageAt.function(target.id()), first.and(later)));
    }

    // an until sees the next values of its page alone, without ENV
    private void until(Paginate paginate, StepAddress at, List<String> nexts) {
        switch (paginate.until()) {
            case IsNull isNull -> {
                if (!nexts.contains(isNull.variable())) {
                    unset(at, "variable", isNull.variable(), untilMessage(paginate, isNull.variable()));
                }
            }
            case IsTrue isTrue -> {
                CompiledExpression expression = table.compiledExpression(TextTable.text(isTrue.expression()));
                if (expression == null) {
                    return;
                }
                for (String variable : expression.variables()) {
                    if (!boundWithoutEnvironment.contains(variable) && !nexts.contains(variable)) {
                        unset(at, "expression", variable, untilMessage(paginate, variable));
                    }
                }
            }
        }
    }

    private static String untilMessage(Paginate paginate, String variable) {
        return "The until of the paginate " + paginate.id() + " reads " + variable + ", which is not a next value of"
                + " its page function " + paginate.page().target() + ": an until sees only the next values of its"
                + " page, without ENV";
    }

    // the steps of a function or of a block, in order; a block under them, and a function a call calls, is later work
    private void steps(List<Step> steps, StepAddress parent, Scope scope, Request function, List<Work> later) {
        Scope at = scope;
        boolean nextsRead = false;
        for (int i = 0; i < steps.size(); i++) {
            StepAddress step = parent.step(STEPS, i);
            switch (steps.get(i)) {
                case Items items -> {
                    at = items(items, step, at, function, parent, later);
                    nextsRead = true;
                }
                case Next _ -> {
                    if (function != null && !nextsRead) {
                        at = nexts(function, parent, at);
                        nextsRead = true;
                    }
                }
                case Call call -> {
                    Scope called = arguments(call, step, at, at.document());
                    later.add(new Enter(model.functions().get(call.target()), step.function(call.target()), called));
                }
                case Store store -> {
                    template(store.key(), step, "key", at, "the key of a store");
                    Scope state = at;
                    store.state().forEach((name, value) -> template(value, step.part("state").key(name), null, state,
                            "the state " + name + " of a store"));
                }
                case Each each -> {
                    query(each.split(), step.part("split"), at, "the split of an each");
                    later.add(new Block(each.steps(), step, at));
                }
                case ProcessStep _ -> at = at.opened();
                case Console _ -> {
                    // reads no variable
                }
            }
        }
    }

    // an items step: its split and its keys are read, then the next values of its function, then each item with its
    // position and its variables
    private Scope items(Items items, StepAddress at, Scope scope, Request function, StepAddress functionAt,
                        List<Work> later) {
        query(items.split(), at.part("split"), scope, "the split of the items");
        // the key is read twice, as the engine reads it (ItemFanOut): once before the next values, to count the
        // positions, and once with each item's variables, after them
        query(items.key(), at.part("key"), scope, "the key of the items");
        Scope after = function == null ? scope : nexts(function, functionAt, scope);
        query(items.key(), at.part("key"), after, "the key of the items");
        Scope item = after.with(POSITION);
        for (Map.Entry<String, Query> variable : items.variables().entrySet()) {
            query(variable.getValue(), at.part("variables").key(variable.getKey()), item,
                    "the variable " + variable.getKey() + " of the items");
            item = item.with(variable.getKey());
        }
        later.add(new Block(items.steps(), at, item));
        return after;
    }

    // every next of a function, in order, each read with those before it
    private Scope nexts(Request function, StepAddress functionAt, Scope scope) {
        Scope at = scope;
        for (int i = 0; i < function.steps().size(); i++) {
            if (function.steps().get(i) instanceof Next(String name, Query query)) {
                query(query, functionAt.step(STEPS, i).part("query"), at, "the next " + name);
                at = at.with(name);
            }
        }
        return at;
    }

    private static List<String> nextNames(Request function) {
        return function.steps().stream().filter(Next.class::isInstance).map(step -> ((Next) step).name()).toList();
    }

    // a call's arguments, read in order when it has a document, then its require names; the variables of the call
    private Scope arguments(Call call, StepAddress at, Scope scope, boolean document) {
        Scope called = scope;
        if (document) {
            for (Map.Entry<String, Query> argument : call.arguments().entrySet()) {
                query(argument.getValue(), at.part("arguments").key(argument.getKey()), called,
                        "the argument " + argument.getKey() + " of the call of " + call.target());
                called = called.with(argument.getKey());
            }
        }
        for (String name : call.require()) {
            if (!called.has(name)) {
                unset(at, "require", name, "The variable " + name + " is required by the call of " + call.target()
                        + ", and a call path from the start function to it does not set it");
            }
        }
        return called;
    }

    private void query(Query query, StepAddress at, Scope scope, String where) {
        switch (query) {
            case LanguageQuery language -> {
                language.bindings().forEach((name, variable) -> {
                    if (!scope.has(variable)) {
                        unset(at, "bindings", variable, "The variable " + variable + " is read by the binding $" + name
                                + " of " + where + notSet);
                    }
                });
                if (language.input() != null) {
                    query(language.input(), at.part("input"), scope, where);
                }
            }
            case Eval eval -> {
                Scope evaluated = scope;
                if (eval.input() != null) {
                    query(eval.input(), at.part("input"), scope, where);
                    evaluated = scope.with(eval.bind());
                }
                CompiledExpression expression = table.compiledExpression(TextTable.text(eval.expression()));
                if (expression != null) {
                    reads(expression.variables(), at, "expression", evaluated, where);
                }
            }
            default -> {
                // the response body and an item stream read no variable
            }
        }
    }

    private void template(Value value, StepAddress at, String field, Scope scope, String where) {
        CompiledTemplate template = table.compiledTemplate(TextTable.text(value));
        if (template != null) {
            reads(template.variables(), at, field, scope, where);
        }
    }

    private void reads(Collection<String> variables, StepAddress at, String field, Scope scope, String where) {
        for (String variable : variables) {
            if (!bound.contains(variable) && !scope.has(variable)) {
                unset(at, field, variable, "The variable " + variable + " is read by " + where + notSet);
            }
        }
    }

    // the first finding of a place and a variable, whichever call path reaches it
    private void unset(StepAddress at, String field, String variable, String message) {
        List<Object> place = new ArrayList<>();
        if (at != null) {
            List<StepAddress.Segment> segments = at.segments();
            place.add(segments.get(segments.size() - at.inFunction().size() - 1));
            place.add(List.copyOf(at.inFunction()));
        }
        place.add(String.valueOf(field));
        place.add(variable);
        findings.putIfAbsent(place, new Finding(at, field, message));
    }

    // an address in its function when one call path reaches the function, else with its call path
    private List<Diagnostic> diagnostics() {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Finding finding : findings.values()) {
            StepAddress at = finding.at();
            if (at != null) {
                List<StepAddress.Segment> segments = at.segments();
                StepAddress.Segment function = segments.get(segments.size() - at.inFunction().size() - 1);
                if (function instanceof StepAddress.Function(String id) && paths.getOrDefault(id, 0) == 1) {
                    List<StepAddress.Segment> own = new ArrayList<>();
                    own.add(function);
                    own.addAll(at.inFunction());
                    at = new StepAddress(own);
                }
            }
            diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, VariableCodes.UNSET, at, finding.field(), null,
                    finding.message(), null));
        }
        return diagnostics;
    }

    private record Finding(StepAddress at, String field, String message) {
    }

    // the variables a step sees: the names set, whether a process step before it may have set any other, and whether
    // a call's arguments are read (a call reads them from the document of its step, which a paginate that is the
    // start function does not have on its first page)
    private record Scope(Set<String> names, boolean open, boolean document) {

        Scope {
            names = Set.copyOf(names);
        }

        boolean has(String name) {
            return open || names.contains(name);
        }

        Scope with(String name) {
            if (names.contains(name)) {
                return this;
            }
            Set<String> more = new LinkedHashSet<>(names);
            more.add(name);
            return new Scope(more, open, document);
        }

        Scope withAll(Collection<String> added) {
            Set<String> more = new LinkedHashSet<>(names);
            more.addAll(added);
            return new Scope(more, open, document);
        }

        Scope opened() {
            return new Scope(names, true, document);
        }

        Scope withDocument() {
            return new Scope(names, open, true);
        }

        // what two paths both set
        Scope and(Scope other) {
            Set<String> both = new LinkedHashSet<>(names);
            both.retainAll(other.names());
            return new Scope(both, open && other.open(), document);
        }
    }

    private sealed interface Work permits Enter, Block {
    }

    // a function entered with the variables its caller gives it
    private record Enter(Function function, StepAddress at, Scope scope) implements Work {
    }

    // the steps of an items or an each block, in the scope of an item or an element
    private record Block(List<Step> steps, StepAddress at, Scope scope) implements Work {
    }
}
