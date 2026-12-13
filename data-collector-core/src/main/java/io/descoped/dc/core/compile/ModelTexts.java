package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.connector.ConnectorValues;
import io.descoped.dc.core.engine.Secrets;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.value.FunctionCodes;
import io.descoped.dc.core.value.FunctionProviders;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles the queries of a checked model that a run evaluates, as the engine asks for them, and checks the calls of
 * functions its values make, into a {@link TextTable}. The functions are those the start function reaches, each
 * compiled once, in the order a walk from the start function first reaches them; then the logins those functions
 * use, in the order of the model; then the specification's headers and parameters. What each part gives:
 * <ul>
 *   <li>a request: its URL, its headers and the value of a text or form body; the when query of each accept; its signer, against the providers of signers; its fetcher,
 *       against the providers of fetchers, with its options and the credentials of the request;</li>
 *   <li>a login by requests: each request as a request function's (its URL, its headers, its body, its accepts
 *       and its signer), the query of each <code>next</code> and of its <code>expires</code>; then its headers and
 *       the origins it lists; a login a request of it uses is compiled as well;</li>
 *   <li>an <code>oauth</code> login: its issuer, its client id, its scope, its resources and its claims; then the
 *       origins it lists;</li>
 *   <li>a feed: what it sends, as a request's; its start: a value, or a URL and its query; the query of its next and
 *       the queries of its stop;</li>
 *   <li>a step: the queries of items, a call and an each, and the split of items and each one that
 *       splits (at the step's field {@code split}); a store's key and each value of its state;</li>
 *   <li>a query: compiled by its language, then its input; the text of a language that reads the document is not
 *       compiled when it holds a <code>${</code>; the bindings of a language that takes them checked, and none
 *       allowed on the split of an each or a query under it, which is evaluated without the run's names;</li>
 *   <li>the specification: its topic, the URL of its source, each of the source's header values and its signer
 *       (at the field {@code source.signer}), each parameter's default.</li>
 * </ul>
 * Each value's calls are checked against the function providers ({@link FunctionCodes#UNKNOWN}). An address is in
 * the model's terms, as the places of a text find it: a value of a record has the record's address and its
 * component as the field ({@code url}, {@code value} of a body, {@code key} of a store, {@code text} of a language
 * query, {@code bindings}, {@code value} of a start); a value in a list or a map has its own address
 * ({@code :headers[name][i]}, {@code :state[name]}) and no field. The identity of a signed body is at the body's
 * {@code sign}, with the field of the identity's value ({@code issuer}, {@code audience}, {@code scope},
 * {@code timeToLive}, {@code claims[name]}). A part of the specification has no address, and the field
 * {@code topic}, {@code source.url}, {@code source.headers[name]} ({@code source.headers[name][i]} when it has more
 * than one value) or {@code parameters[name]}.
 */
final class ModelTexts {

    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String BODY = "body";
    private static final String HEADERS = "headers";
    private static final String SIGNER = "signer";

    private final Specification model;
    private final TextTable table;
    private final Set<String> reached = new LinkedHashSet<>();
    private final Set<String> logins = new LinkedHashSet<>();
    // the names the specification makes secret, made when a fetch with first needs them
    private Secrets secrets;

    private ModelTexts(Specification model, QueryLanguages languages, FunctionProviders functions,
                       SignerProviders signers, FetcherProviders fetchers, LanguageFeatures features) {
        this.model = model;
        this.table = new TextTable(languages, functions, signers, fetchers, model.uses().keySet(), features);
    }

    /**
     * Compiles the texts and queries of a model the checks and the limits found no error in.
     *
     * @param model     the model
     * @param languages the query languages, which have every language the model names
     * @param functions the functions of the providers, which the calls of the model's values are checked against
     * @param signers   the signers of the providers, which each signed by is checked against
     * @param fetchers  the fetchers of the providers, which each fetch with is checked against
     * @param features  the features dc has, which say what a name of the wrong kind is
     * @return the table, with its diagnostics
     */
    static TextTable compile(Specification model, QueryLanguages languages, FunctionProviders functions,
                             SignerProviders signers, FetcherProviders fetchers, LanguageFeatures features) {
        ModelTexts texts = new ModelTexts(model, languages, functions, signers, fetchers, features);
        texts.reach(model.start());
        if (model.functions().get(model.start()) instanceof Journey) {
            // a crawl beside a journey, the start, runs once the journey has ended: ModelChecks and the engine reach
            // it so, and it is compiled as any crawl is
            model.functions().values().stream().filter(Crawl.class::isInstance).forEach(crawl -> texts.reach(crawl.id()));
        }
        // a login of a login is reached through the login that uses it, which may come later in the model
        Set<String> compiled = new LinkedHashSet<>();
        while (compiled.size() < texts.logins.size()) {
            for (Login login : model.logins()) {
                if (texts.logins.contains(login.id()) && compiled.add(login.id())) {
                    texts.login(login);
                }
            }
            texts.logins.retainAll(model.logins().stream().map(Login::id).toList());
        }
        texts.sourceHeaders();
        texts.table.value(null, "topic", model.topic());
        if (model.source() != null) {
            texts.table.value(null, "source.url", model.source().url());
            texts.table.signer(null, "source.signer", model.source().signer());
            for (int i = 0; i < model.source().limitsFor().size(); i++) {
                texts.table.value(null, "source.limitsFor[" + i + "].origin", model.source().limitsFor().get(i)
                        .origin());
            }
            for (Map.Entry<String, Limits> block : ModelLimits.blocks(model.source()).entrySet()) {
                List<Cost> costs = block.getValue().costs();
                for (int i = 0; i < costs.size(); i++) {
                    texts.costQuery(ModelLimits.costQuery(costs.get(i)), block.getKey() + ".costs[" + i + "]");
                }
            }
        }
        model.parameters().forEach((name, value) -> texts.table.value(null, "parameters[" + name + "]", value));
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
            case Feed feed -> feed(feed, at);
            case Crawl crawl -> crawl(crawl, at);
            case Journey journey -> journey(journey, at);
            case Connector connector -> connector(connector);
        }
    }

    // a connector: its logins, and the values of its block
    private void connector(Connector connector) {
        logins.addAll(connector.logins());
        for (ConnectorValues.Written value : ConnectorValues.of(connector)) {
            table.value(value.at(), null, value.value());
        }
    }

    // a journey in a browser: its values, its URL, the URLs of its go to and wait for url, the option of a select and
    // the text of a wait for; the selector of each step in the browser, evaluated without the run's names; its fetcher,
    // which must offer sessions. A journey by requests: each request as a request function's (its URL, its headers,
    // its body, its accepts and its signer), the query of each next and the queries of its wait; a login a request of
    // it uses is compiled as well. Then its steps on the page or the answer, as a request's
    private void journey(Journey journey, StepAddress at) {
        if (journey.walk() instanceof ByRequests requests) {
            for (int i = 0; i < requests.requests().size(); i++) {
                JourneyRequest request = requests.requests().get(i);
                StepAddress requestAt = at.part("requests").index(i);
                if (request.login() != null) {
                    logins.add(request.login());
                }
                sending(request.url(), request.headers(), request.body(), request.accept(), requestAt);
                table.signer(requestAt, SIGNER, request.signer());
                for (int j = 0; j < request.next().size(); j++) {
                    query(request.next().get(j).query(), requestAt.part("next").index(j).part("query"), false);
                }
                if (request.until() != null) {
                    query(request.until().left(), requestAt.part("until").part("left"), false);
                    query(request.until().right(), requestAt.part("until").part("right"), false);
                }
            }
            steps(journey.steps(), at);
            return;
        }
        InBrowser browser = journey.inBrowser();
        table.session(at, browser.fetch(), toSigningSource(browser.url()));
        table.value(at, "url", browser.url());
        for (int i = 0; i < browser.steps().size(); i++) {
            StepAddress step = at.part("browserSteps").index(i);
            switch (browser.steps().get(i)) {
                case GoTo(var url) -> table.value(step, "url", url);
                case TypeSecret(var target, var secret) -> {
                    query(target, step.part("target"), true);
                    table.value(step, "secret", secret);
                }
                case Click(var target) -> query(target, step.part("target"), true);
                case SelectOption(var target, var option) -> {
                    query(target, step.part("target"), true);
                    table.value(step, "option", option);
                }
                case WaitFor(WaitFor.Url(var url), _) -> table.value(step, "until", url);
                case WaitFor(WaitFor.Text(var text), _) -> table.value(step, "until", text);
                case WaitFor(WaitFor.Element(var selector), _) -> query(selector, step.part("until"), true);
                case WaitFor(WaitFor.Redirect(), _) -> {
                    // the issuer's redirect has no value
                }
            }
        }
        steps(journey.steps(), at);
    }

    // a crawl's values: its URL, its scope, the URLs of its sitemaps and its robots prefixes; the query of the region
    // of its links; and the fetcher of its HTML pages, which has no login and goes where the source's signer would
    // not sign it, as a request's
    private void crawl(Crawl crawl, StepAddress at) {
        if (crawl.login() != null) {
            logins.add(crawl.login());
        }
        table.fetch(at, crawl.fetch(), crawl.login() != null, toSigningSource(crawl.url()), List.of());
        table.value(at, "url", crawl.url());
        for (int i = 0; i < crawl.within().size(); i++) {
            Within within = crawl.within().get(i);
            StepAddress line = at.part("within").index(i);
            table.value(line, "prefix", within.prefix());
            for (int j = 0; j < within.except().size(); j++) {
                table.value(line.part("except").index(j), null, within.except().get(j));
            }
        }
        for (int i = 0; i < crawl.sitemaps().size(); i++) {
            if (crawl.sitemaps().get(i) instanceof SitemapUrl(var url)) {
                table.value(at.part("sitemaps").index(i), null, url);
            }
        }
        for (int i = 0; i < crawl.robotsAllow().size(); i++) {
            table.value(at.part("robotsAllow").index(i), null, crawl.robotsAllow().get(i));
        }
        if (crawl.follow() != null && crawl.follow().region() != null) {
            // the region of a page's links, evaluated without the run's names
            query(crawl.follow().region(), at.part("follow").part("region"), true);
        }
    }

    private void request(Request request, StepAddress at) {
        if (request.login() != null) {
            logins.add(request.login());
        }
        sending(request.url(), request.headers(), request.body(), request.accept(), at);
        table.signer(at, SIGNER, request.signer());
        table.fetch(at, request.fetch(), request.login() != null || request.signer() != null,
                toSigningSource(request.url()), secretHeaders(request.fetch(), request.id(), request.headers()));
        steps(request.steps(), at);
    }

    // the names of a function's own headers that are secret, by their names (the secret headers dc knows without a
    // configuration) or by what they hold (a setting, a call, a secret name), when it fetches through a fetcher
    private List<String> secretHeaders(Fetch fetch, String function, Map<String, List<Value>> headers) {
        if (fetch == null || headers.isEmpty()) {
            return List.of();
        }
        if (secrets == null) {
            secrets = Secrets.of((ConfigurationMap) null, model);
        }
        Masking masking = secrets.in(function);
        return headers.keySet().stream().filter(masking::isSecret).toList();
    }

    // whether a URL goes, as its text says, to the source's origin (it starts with /) and the source has a signer
    private boolean toSigningSource(Value url) {
        return model.source() != null && model.source().signer() != null && url instanceof Template(var text)
                && text.startsWith("/");
    }

    // what a request sends, and the when queries of its accepts
    private void sending(Value url, Map<String, List<Value>> headers, RequestBody body,
                         List<io.descoped.dc.api.model.api.Accept> accept, StepAddress at) {
        table.value(at, "url", url);
        headers(headers, at.part(HEADERS));
        switch (body) {
            case Text(var value) -> table.value(at.part(BODY), "value", value);
            case Form(var value) -> table.value(at.part(BODY), "value", value);
            case Multipart(var parts) -> {
                for (int i = 0; i < parts.size(); i++) {
                    Part part = parts.get(i);
                    StepAddress partAt = at.part(BODY).part("parts").index(i);
                    table.value(partAt.part("value"), null, part.value());
                    table.value(partAt.part("file"), null, part.file());
                }
            }
            case null -> {
                // no body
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
        switch (login) {
            case RequestLogin requests -> requests(requests, at);
            case JourneyLogin _ -> {
                // a login from a journey has no value of its own but its origins
            }
            case OAuthLogin oauth -> {
                table.value(at, "issuer", oauth.issuer());
                table.value(at, "clientId", oauth.clientId());
                table.value(at, "redirect", oauth.redirect());
                table.value(at, "scope", oauth.scope());
                table.value(at, "level", oauth.level());
                for (int i = 0; i < oauth.resources().size(); i++) {
                    table.value(at.part("resources").index(i), null, oauth.resources().get(i));
                }
                oauth.claims().forEach((name, claim) -> table.value(at.part("claims").key(name), null, claim));
            }
        }
        for (int i = 0; i < login.origins().size(); i++) {
            table.value(at.part("origins").index(i), null, login.origins().get(i));
        }
    }

    private void requests(RequestLogin login, StepAddress at) {
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            if (request.login() != null) {
                logins.add(request.login());
            }
            sending(request.url(), request.headers(), request.body(), request.accept(), requestAt);
            table.signer(requestAt, SIGNER, request.signer());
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
                table.value(at.key(name).index(i), null, values.get(i));
            }
        });
    }

    // a feed: its start, what a page sends, its steps, its next and its stop
    private void feed(Feed feed, StepAddress at) {
        if (feed.login() != null) {
            logins.add(feed.login());
        }
        Start start = feed.start();
        StepAddress startAt = at.part("start");
        if (start.isRequest()) {
            table.value(startAt, "url", start.url());
            query(start.query(), startAt.part("query"), false);
        } else {
            table.value(startAt, "value", start.value());
        }
        sending(feed.url(), feed.headers(), null, feed.accept(), at);
        table.signer(at, SIGNER, feed.signer());
        table.fetch(at, feed.fetch(), feed.login() != null || feed.signer() != null,
                toSigningSource(feed.url()) || (start.isRequest() && toSigningSource(start.url())),
                secretHeaders(feed.fetch(), feed.id(), feed.headers()));
        steps(feed.steps(), at);
        query(feed.next().query(), at.part("next").part("query"), false);
        if (feed.stop() != null) {
            query(feed.stop().left(), at.part("stop").part("left"), false);
            query(feed.stop().right(), at.part("stop").part("right"), false);
        }
        for (int i = 0; i < feed.carry().size(); i++) {
            if (feed.carry().get(i).value() instanceof CarryQuery(var query)) {
                query(query, at.part("carry").index(i).part("query"), false);
            }
        }
    }

    private void steps(List<Step> steps, StepAddress parent) {
        for (int i = 0; i < steps.size(); i++) {
            StepAddress at = parent.step(STEPS, i);
            switch (steps.get(i)) {
                case Items items -> items(items, at);
                case Call call -> call(call, at);
                case StoreStep store -> store(store, at);
                case Each(var split, var inner) -> {
                    query(split, at.part(SPLIT), true);
                    table.split(at, split);
                    steps(inner, at);
                }
                default -> {
                    // a process holds no text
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

    private void store(StoreStep store, StepAddress at) {
        table.value(at, "key", store.key());
        store.state().forEach((name, value) -> table.value(at.part("state").key(name), null, value));
    }

    private void query(Query query, StepAddress at, boolean withoutVariables) {
        switch (query) {
            case LanguageQuery language -> language(language, at, withoutVariables);
            default -> {
                // the response body, the items of a stream, a name and a literal are not compiled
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

    // the query of a cost line, with the queries it reads, each compiled at the cost line's field
    private void costQuery(Query query, String field) {
        if (query instanceof LanguageQuery language) {
            QueryLanguage provider = table.language(language.language());
            table.query(null, field, provider, language.text());
            if (language.input() != null) {
                costQuery(language.input(), field);
            }
        }
    }

    // the source's headers: the index of a value too when a header has more than one
    private void sourceHeaders() {
        model.sourceHeaders().forEach((name, values) -> {
            String field = "source." + HEADERS + "[" + name + "]";
            for (int i = 0; i < values.size(); i++) {
                table.value(null, values.size() == 1 ? field : field + "[" + i + "]", values.get(i));
            }
        });
    }
}
