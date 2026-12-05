package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Call;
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
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.query.QueryLanguages;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles the texts and queries of a checked model that a run evaluates, as the engine asks for them, into a
 * {@link TextTable}. The functions are those the start function reaches, each compiled once, in the order a walk from
 * the start function first reaches them; then the logins those functions use, in the order of the model; then the
 * specification's headers and variables. What each part gives:
 * <ul>
 *   <li>a request: its URL and its headers as templates, the value of a text or form body as a template, and for a
 *       signed body the issuer and the time to live of the identity as templates; the when query of each accept;</li>
 *   <li>a login: each request as a request function's (its URL, its headers, its body and its accepts), the query of
 *       each <code>next</code> and of its <code>expires</code>; then its headers as templates;</li>
 *   <li>a paginate: the cursor's variable as an expression, and its until: an expression as an expression and a
 *       template, a variable's name as a template;</li>
 *   <li>a step: the queries of items, a next step, a call and an each, and the split of items and each one that
 *       splits (at the step's field {@code split}); a store's key as a template, and each name of its state as an
 *       expression and each value as a template;</li>
 *   <li>a query: compiled by its language, then its input; the text of a language that reads the document is not
 *       compiled when it holds a <code>${</code>; the expression of an evaluation as an expression that is JEXL; the
 *       bindings of a language that takes them checked, and none allowed on the split of an each or a query under it,
 *       which is evaluated without the run's variables;</li>
 *   <li>the specification: each header value as a template, each variable as an expression.</li>
 * </ul>
 * An address is in the model's terms, as the source map of a text finds it: a value of a record has the record's
 * address and its component as the field ({@code url}, {@code value} of a body, {@code key} of a store, {@code text}
 * of a language query, {@code expression} of an evaluation, {@code bindings}, {@code variable} of a cursor or an
 * until); a value in a list or a map has its own address ({@code :headers[name][i]}, {@code :state[name]}) and no
 * field. The identity of a signed body is at the body's {@code sign}, with the field {@code issuer} or
 * {@code timeToLive}. A header or a variable of the specification has no address, and the field
 * {@code headers[name]} ({@code headers[name][i]} when it has more than one value) or {@code variables[name]}.
 */
final class ModelTexts {

    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String BODY = "body";
    private static final String EXPRESSION = "expression";
    private static final String VARIABLE = "variable";
    private static final String HEADERS = "headers";

    private final Specification model;
    private final TextTable table;
    private final Set<String> reached = new LinkedHashSet<>();
    private final Set<String> logins = new LinkedHashSet<>();

    private ModelTexts(Specification model, QueryLanguages languages) {
        this.model = model;
        this.table = new TextTable(languages);
    }

    /**
     * Compiles the texts and queries of a model the checks and the limits found no error in.
     *
     * @param model     the model
     * @param languages the query languages, which have every language the model names
     * @return the table, with its diagnostics
     */
    static TextTable compile(Specification model, QueryLanguages languages) {
        ModelTexts texts = new ModelTexts(model, languages);
        texts.reach(model.start());
        for (Login login : model.logins()) {
            if (texts.logins.contains(login.id())) {
                texts.login(login);
            }
        }
        texts.specificationHeaders();
        model.variables().forEach((name, value) ->
                texts.table.expression(null, "variables[" + name + "]", TextTable.text(value)));
        return texts.table;
    }

    // a function, the first time a call reaches it
    private void reach(String functionId) {
        Function function = model.functions().get(functionId);
        if (function == null || !reached.add(functionId)) {
            return;
        }
        StepAddress at = StepAddress.of(functionId);
        switch (function) {
            case Request request -> request(request, at);
            case Paginate paginate -> paginate(paginate, at);
        }
    }

    private void request(Request request, StepAddress at) {
        if (request.login() != null) {
            logins.add(request.login());
        }
        sending(request.url(), request.headers(), request.body(), request.accept(), at);
        steps(request.steps(), at);
    }

    // what a request sends, and the when queries of its accepts
    private void sending(Value url, Map<String, List<Value>> headers, RequestBody body,
                         List<io.descoped.dc.api.model.Accept> accept, StepAddress at) {
        table.template(at, "url", TextTable.text(url));
        headers(headers, at.part(HEADERS));
        switch (body) {
            case Text text -> body(text.value(), text.sign(), at.part(BODY));
            case Form form -> body(form.value(), form.sign(), at.part(BODY));
            case null, default -> {
                // no body, or parts sent as written
            }
        }
        for (int i = 0; i < accept.size(); i++) {
            if (accept.get(i).when() != null) {
                query(accept.get(i).when().query(), at.part("accept").index(i).part("when").part("query"), false);
            }
        }
    }

    private void login(Login login) {
        StepAddress at = StepAddress.login(login.id());
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            sending(request.url(), request.headers(), request.body(), request.accept(), requestAt);
            for (int j = 0; j < request.next().size(); j++) {
                query(request.next().get(j).query(), requestAt.part("next").index(j).part("query"), false);
            }
            if (request.expires() != null) {
                query(request.expires(), requestAt.part("expires"), false);
            }
        }
        headers(login.headers(), at.part(HEADERS));
    }

    private void headers(Map<String, List<Value>> headers, StepAddress at) {
        headers.forEach((name, values) -> {
            for (int i = 0; i < values.size(); i++) {
                table.template(at.key(name).index(i), null, TextTable.text(values.get(i)));
            }
        });
    }

    // a signed body: the identity's issuer and time to live, then the value
    private void body(Value value, Sign sign, StepAddress at) {
        if (sign != null) {
            JwtIdentity identity = model.identities().stream().filter(each -> each.id().equals(sign.identity()))
                    .findFirst().orElse(null);
            if (identity != null) {
                table.template(at.part("sign"), "issuer", TextTable.text(identity.issuer()));
                table.template(at.part("sign"), "timeToLive", TextTable.text(identity.timeToLive()));
            }
        }
        table.template(at, "value", TextTable.text(value));
    }

    private void paginate(Paginate paginate, StepAddress at) {
        table.expression(at.part("cursor"), VARIABLE, "${" + paginate.cursor().variable() + "}");
        StepAddress page = at.step("page", 0);
        call(paginate.page(), page);
        StepAddress until = at.part("until");
        switch (paginate.until()) {
            case IsTrue isTrue -> {
                String text = TextTable.text(isTrue.expression());
                table.expression(until, EXPRESSION, text);
                table.template(until, EXPRESSION, text);
            }
            case IsNull isNull -> table.template(until, VARIABLE, isNull.variable());
        }
    }

    private void steps(List<Step> steps, StepAddress parent) {
        for (int i = 0; i < steps.size(); i++) {
            StepAddress at = parent.step(STEPS, i);
            switch (steps.get(i)) {
                case Items items -> items(items, at);
                case Next next -> query(next.query(), at.part("query"), false);
                case Call call -> call(call, at);
                case Store store -> store(store, at);
                case Each each -> {
                    query(each.split(), at.part(SPLIT), true);
                    table.split(at, each.split());
                    steps(each.steps(), at);
                }
                default -> {
                    // a process and a console hold no text
                }
            }
        }
    }

    private void items(Items items, StepAddress at) {
        query(items.split(), at.part(SPLIT), false);
        table.split(at, items.split());
        query(items.key(), at.part("key"), false);
        items.variables().forEach((name, query) -> query(query, at.part("variables").key(name), false));
        steps(items.steps(), at);
    }

    private void call(Call call, StepAddress at) {
        call.arguments().forEach((name, query) -> query(query, at.part("arguments").key(name), false));
        reach(call.target());
    }

    private void store(Store store, StepAddress at) {
        table.template(at, "key", TextTable.text(store.key()));
        store.state().forEach((name, value) -> {
            StepAddress entry = at.part("state").key(name);
            table.expression(entry, null, name);
            table.template(entry, null, TextTable.text(value));
        });
    }

    private void query(Query query, StepAddress at, boolean withoutVariables) {
        switch (query) {
            case LanguageQuery language -> language(language, at, withoutVariables);
            case Eval eval -> {
                table.value(at, EXPRESSION, TextTable.text(eval.expression()));
                if (eval.input() != null) {
                    query(eval.input(), at.part("input"), withoutVariables);
                }
            }
            default -> {
                // the response body and the items of a stream are not compiled
            }
        }
    }

    // a checked model within the limits names a language dc has; a query of a language that reads the document has
    // no input, one of a language that reads its input has one, and one of a language without bindings has none
    private void language(LanguageQuery query, StepAddress at, boolean withoutVariables) {
        QueryLanguage language = table.language(query.language());
        if (language.takesBindings()) {
            table.bindings(at, query.bindings(), withoutVariables);
        }
        if (language.readsInput() || table.isNotTemplate(at, language, query.text())) {
            table.query(at, language, query.text());
        }
        if (query.input() != null) {
            query(query.input(), at.part("input"), withoutVariables);
        }
    }

    // the specification's headers: the index of a value too when a header has more than one
    private void specificationHeaders() {
        model.headers().forEach((name, values) -> {
            String field = HEADERS + "[" + name + "]";
            for (int i = 0; i < values.size(); i++) {
                table.template(null, values.size() == 1 ? field : field + "[" + i + "]", TextTable.text(values.get(i)));
            }
        });
    }
}
