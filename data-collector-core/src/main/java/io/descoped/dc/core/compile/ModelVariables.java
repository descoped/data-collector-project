package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Signer;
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
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.connector.ConnectorValues;
import io.descoped.dc.core.value.Values;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks that every name a run reads is one the place that reads it sees: what the engine would fail on in the middle
 * of a run, found before it runs ({@link VariableCodes}). It runs on a model the checks, the limits and the compile of
 * the texts found no error in, and checks each function the start function reaches once, on its own: nothing is
 * inherited from a caller, so what a function sees does not depend on who calls it.
 * <p>
 * What a place sees:
 * <ul>
 *   <li>a function: the parameters of the specification and its own parameters, which every call of it gives
 *       ({@code check.missing-argument}); a feed's page also its paging value, which its URL must read
 *       ({@link VariableCodes#PAGING_UNREAD}), and its steps, its {@code next} and its {@code stop} too; its start
 *       reads the function's names only;</li>
 *   <li>an item: its {@code key} and its {@code var} lines, each seeing those before it;</li>
 *   <li>a call: its arguments are read in the scope of the step it is in;</li>
 *   <li>a {@code process} step: anything, so no read after it in its function is a finding;</li>
 *   <li>the specification: its topic, the URL of its source and the source's headers read its parameters, and only
 *       them, as the engine fills them in; the default of a parameter reads the parameters written before it; one a
 *       task gives is a value and is not read;</li>
 *   <li>a journey by requests: a request sees the parameters of the specification and the {@code next} values of the
 *       requests before it, and so do its {@code next} lines and its {@code wait for}; its steps on the answer see
 *       every {@code next} value of its requests too, as a function's steps see its parameters;</li>
 *   <li>a login, which runs apart from the request that uses it: the specification's parameters; a request of a login
 *       by requests sees the {@code next} values of the requests before it, a {@code next} and an {@code expires} of
 *       a request those of its request before it too, and the login's headers all of them; the lines of an
 *       {@code oauth} login the parameters only. Each login a reached function uses, or a request of a login, is
 *       checked once.</li>
 * </ul>
 * What a value reads is its names ({@link Values#names}): each <code>${name}</code> of a template, and each name that
 * is an argument of a call; a binding and a {@link Reference} read their name. A setting reads no name.
 * <p>
 * A finding is reported once for its place and its name, at the address of the part that holds what reads it, with
 * its field, as the compile of the texts gives them, in its function or its login. A finding about the topic, the
 * source or a parameter of the specification has no address. A name given to the worker that is not a parameter of
 * the specification is a finding too ({@link VariableCodes#UNKNOWN_PARAMETER}). A message names the variable and where
 * it is read, never a value or a text.
 */
final class ModelVariables {

    private static final String STEPS = "steps";
    private static final String KEY = "key";
    private static final String SIGNER = "signer";
    private static final String IN_A_FUNCTION = ": a function sees the parameters of the specification and its own,"
            + " its paging value in a feed, and the key and the variables of an item; nothing of its caller";
    private static final String IN_THE_SPECIFICATION = ": the topic, the source and its headers see the parameters"
            + " of the specification, and nothing else";
    private static final String IN_A_LOGIN = ": a login sees the parameters of the specification and the next values"
            + " of its requests before it";

    private final Specification model;
    // the values given for the parameters, as text
    private final Map<String, String> given;
    // the first finding of each place and variable
    private final Map<List<Object>, Diagnostic> findings = new LinkedHashMap<>();
    // the logins the functions reached use
    private final Set<String> logins = new LinkedHashSet<>();
    // why a variable a text reads is not seen: in a function, or in a login
    private String notSeen = IN_A_FUNCTION;

    private ModelVariables(Specification model, Map<String, String> given) {
        this.model = model;
        this.given = given;
    }

    /**
     * Checks the variables a run of a model reads.
     *
     * @param model the model, which the checks, the limits and the compile of its queries found no error in
     * @param given the values given for the parameters, as text
     * @return the diagnostics, each an error
     */
    static List<Diagnostic> check(Specification model, Map<String, String> given) {
        ModelVariables variables = new ModelVariables(model, given);
        List<Diagnostic> diagnostics = new ArrayList<>(variables.unknown());
        diagnostics.addAll(variables.paging());
        variables.specification();
        Set<String> parameters = model.parameters().keySet();
        for (Function function : variables.reached()) {
            Scope scope = new Scope(parameters, false).with(function.parameters());
            StepAddress at = StepAddress.of(function.id());
            switch (function) {
                case Request request -> variables.request(request, at, scope);
                case Feed feed -> variables.feed(feed, at, scope);
                case Crawl crawl -> variables.crawl(crawl, at, scope);
                case Journey journey -> variables.journey(journey, at, scope);
                case Connector connector -> variables.connector(connector, scope);
            }
        }
        variables.notSeen = IN_A_LOGIN;
        // a login of a login is reached through the login that uses it, which may come later in the model
        Set<String> checked = new LinkedHashSet<>();
        while (checked.size() < variables.logins.size()) {
            for (Login login : model.logins()) {
                if (variables.logins.contains(login.id()) && checked.add(login.id())) {
                    variables.login(login, new Scope(parameters, false));
                }
            }
            variables.logins.retainAll(model.logins().stream().map(Login::id).toList());
        }
        diagnostics.addAll(variables.findings.values());
        return diagnostics;
    }

    // a name given to the worker that the specification does not declare as a parameter, and a value that does not
    // read as the type of its parameter's default
    private List<Diagnostic> unknown() {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Map.Entry<String, String> value : given.entrySet()) {
            String name = value.getKey();
            Value parameter = model.parameters().get(name);
            if (parameter != null) {
                try {
                    ParameterValues.typed(parameter, value.getValue());
                } catch (IllegalArgumentException e) {
                    diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, VariableCodes.PARAMETER_TYPE, null,
                            "parameters[" + name + "]", null, "The value given for the parameter " + name + " does not"
                            + " read as the type of its default: the parameter " + e.getMessage(), null));
                }
            } else {
                diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, VariableCodes.UNKNOWN_PARAMETER, null,
                        "parameters", null, "The value " + name + " is given, and the specification has no parameter"
                        + " of that name" + (model.parameters().isEmpty() ? "" : ": it has "
                        + String.join(", ", model.parameters().keySet())), null));
            }
        }
        return diagnostics;
    }

    // the URL of every feed reads its paging value, or each page would ask for the same URL
    private List<Diagnostic> paging() {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Function function : model.functions().values()) {
            if (function instanceof Feed feed) {
                String name = feed.start().name();
                if (!Values.names(feed.url()).contains(name)) {
                    diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, VariableCodes.PAGING_UNREAD,
                            StepAddress.of(feed.id()), "url", null, "The URL of the feed " + feed.id() + " does not"
                            + " read its paging value " + name + ": every page would ask for the same URL; write"
                            + " ${" + name + "} where the page goes", null));
                }
            }
        }
        return diagnostics;
    }

    // the functions the start function reaches, each once, in the order a walk from it first reaches them
    private List<Function> reached() {
        Map<String, Function> reached = new LinkedHashMap<>();
        Deque<String> pending = new ArrayDeque<>();
        if (model.functions().get(model.start()) instanceof Journey) {
            // a crawl beside a journey, the start, runs once the journey has ended, whichever way its login names it
            model.functions().values().stream().filter(Crawl.class::isInstance).forEach(crawl -> pending.push(crawl.id()));
        }
        pending.push(model.start());
        while (!pending.isEmpty()) {
            Function function = model.functions().get(pending.pop());
            if (function == null || reached.putIfAbsent(function.id(), function) != null) {
                continue;
            }
            List<Step> steps = switch (function) {
                case Request request -> request.steps();
                case Feed feed -> feed.steps();
                case Crawl _, Connector _ -> List.of();
                case Journey journey -> journey.steps();
            };
            Deque<List<Step>> blocks = new ArrayDeque<>();
            blocks.push(steps);
            List<String> called = new ArrayList<>();
            while (!blocks.isEmpty()) {
                for (Step step : blocks.pop()) {
                    switch (step) {
                        case Call call -> called.add(call.target());
                        case Items items -> blocks.push(items.steps());
                        case Each each -> blocks.push(each.steps());
                        default -> {
                            // a store or a process calls nothing
                        }
                    }
                }
            }
            for (int i = called.size() - 1; i >= 0; i--) {
                pending.push(called.get(i));
            }
        }
        return List.copyOf(reached.values());
    }

    // the topic, the URL of the source and its headers read the parameters, which is all the engine fills them in
    // with; a default reads the parameters before it, and one a task gives is not read
    private void specification() {
        notSeen = IN_THE_SPECIFICATION;
        Scope parameters = new Scope(model.parameters().keySet(), false);
        template(model.topic(), null, "topic", parameters, "the topic");
        if (model.source() != null) {
            template(model.source().url(), null, "source.url", parameters, "the URL of the source");
            signer(model.source().signer(), null, "source.signer", parameters, "the signer of the source");
            for (int i = 0; i < model.source().limitsFor().size(); i++) {
                template(model.source().limitsFor().get(i).origin(), null, "source.limitsFor[" + i + "].origin",
                        parameters, "the origin of a limits for block of the source");
            }
        }
        model.sourceHeaders().forEach((name, values) -> {
            String field = "source.headers[" + name + "]";
            for (int i = 0; i < values.size(); i++) {
                template(values.get(i), null, values.size() == 1 ? field : field + "[" + i + "]", parameters,
                        "the source's header " + name);
            }
        });
        Set<String> before = new LinkedHashSet<>();
        model.parameters().forEach((name, value) -> {
            if (!given.containsKey(name)) {
                for (String variable : Values.names(value)) {
                    if (!before.contains(variable)) {
                        unset(null, "parameters[" + name + "]", variable, "The variable " + variable + " is read by"
                                + " the default of the parameter " + name + ", and it is not a parameter written"
                                + " before it");
                    }
                }
            }
            before.add(name);
        });
        notSeen = IN_A_FUNCTION;
    }

    // a request reads its names; its steps then read its response
    private void request(Request request, StepAddress at, Scope scope) {
        if (request.login() != null) {
            logins.add(request.login());
        }
        sending(request.url(), request.headers(), request.body(), request.accept(), at, scope,
                "the request " + request.id());
        signer(request.signer(), at, SIGNER, scope, "the signer of the request " + request.id());
        fetch(request.fetch(), at, scope, "the fetcher of the request " + request.id());
        steps(request.steps(), at, scope);
    }

    // what a request sends, and the when queries of its accepts
    private void sending(Value url, Map<String, List<Value>> headers, RequestBody body,
                         List<io.descoped.dc.api.model.api.Accept> accept, StepAddress at, Scope scope, String request) {
        template(url, at, "url", scope, "the URL of " + request);
        headers.forEach((name, values) -> {
            for (int i = 0; i < values.size(); i++) {
                template(values.get(i), at.part("headers").key(name).index(i), null, scope, "the header " + name);
            }
        });
        switch (body) {
            case Text(var value) -> template(value, at.part("body"), "value", scope, "the body");
            case Form(var value) -> template(value, at.part("body"), "value", scope, "the body");
            case Multipart(var parts) -> {
                for (int i = 0; i < parts.size(); i++) {
                    Part part = parts.get(i);
                    StepAddress partAt = at.part("body").part("parts").index(i);
                    template(part.value(), partAt.part("value"), null, scope, "a part of the body");
                    template(part.file(), partAt.part("file"), null, scope, "the file name of a part");
                }
            }
            case null -> {
                // no body
            }
        }
        for (int i = 0; i < accept.size(); i++) {
            if (accept.get(i).when() != null) {
                query(accept.get(i).when().query(), at.part("accept").index(i).part("when").part("query"), scope,
                        "the when of an accept");
            }
        }
    }

    // a login in the scope of the specification's parameters: each request with the next values of those before it,
    // then the headers
    private void login(Login login, Scope parameters) {
        StepAddress at = StepAddress.login(login.id());
        String of = " of the login " + login.id();
        switch (login) {
            case RequestLogin requests -> requests(requests, at, parameters, of);
            case JourneyLogin _ -> {
                // a login from a journey has no value of its own but its origins
            }
            case OAuthLogin oauth -> {
                template(oauth.issuer(), at, "issuer", parameters, "the issuer" + of);
                template(oauth.clientId(), at, "clientId", parameters, "the client id" + of);
                template(oauth.scope(), at, "scope", parameters, "the scope" + of);
                template(oauth.redirect(), at, "redirect", parameters, "the redirect URI" + of);
                template(oauth.level(), at, "level", parameters, "the level" + of);
                for (int i = 0; i < oauth.resources().size(); i++) {
                    template(oauth.resources().get(i), at.part("resources").index(i), null, parameters,
                            "a resource" + of);
                }
                oauth.claims().forEach((claim, value) -> template(value, at.part("claims").key(claim), null,
                        parameters, "the claim " + claim + of));
            }
        }
        for (int i = 0; i < login.origins().size(); i++) {
            template(login.origins().get(i), at.part("origins").index(i), null, parameters, "an origin" + of);
        }
    }

    private void requests(RequestLogin login, StepAddress at, Scope parameters, String of) {
        Scope scope = parameters;
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
            StepAddress requestAt = at.part("requests").index(i);
            if (request.login() != null) {
                logins.add(request.login());
            }
            sending(request.url(), request.headers(), request.body(), request.accept(), requestAt, scope,
                    "the request " + (i + 1) + of);
            signer(request.signer(), requestAt, SIGNER, scope, "the signer of the request " + (i + 1) + of);
            for (int j = 0; j < request.next().size(); j++) {
                Next next = request.next().get(j);
                query(next.query(), requestAt.part("next").index(j).part("query"), scope, "the next " + next.name()
                        + of);
                scope = scope.with(List.of(next.name()));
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

    // the names the arguments of a signer read, with the names of the request it signs
    private void signer(Signer signer, StepAddress at, String field, Scope scope, String where) {
        if (signer != null) {
            reads(signer.arguments().values().stream().filter(Reference.class::isInstance)
                    .map(argument -> ((Reference) argument).name()).toList(), at, field, scope, where);
        }
    }

    // the names the options of a fetcher read, with the names of the request it fetches
    private void fetch(Fetch fetch, StepAddress at, Scope scope, String where) {
        if (fetch != null) {
            reads(fetch.options().values().stream().filter(Reference.class::isInstance)
                    .map(option -> ((Reference) option).name()).toList(), at, "fetch", scope, where);
        }
    }

    // a journey in a browser: its values and selectors, which see the specification's parameters only; by requests:
    // each request sees the next values of the requests before it, and its next and its wait those too; then its steps
    // on the page or the answer, which see every next value of its requests beside the parameters
    private void journey(Journey journey, StepAddress at, Scope scope) {
        String of = " of the journey " + journey.id();
        if (journey.walk() instanceof ByRequests requests) {
            Scope seen = scope;
            for (int i = 0; i < requests.requests().size(); i++) {
                JourneyRequest request = requests.requests().get(i);
                StepAddress requestAt = at.part("requests").index(i);
                if (request.login() != null) {
                    logins.add(request.login());
                }
                sending(request.url(), request.headers(), request.body(), request.accept(), requestAt, seen,
                        "the request " + (i + 1) + of);
                signer(request.signer(), requestAt, SIGNER, seen, "the signer of the request " + (i + 1) + of);
                if (request.until() != null) {
                    query(request.until().left(), requestAt.part("until").part("left"), seen, "the wait" + of);
                    query(request.until().right(), requestAt.part("until").part("right"), seen, "the wait" + of);
                }
                Scope before = seen;
                for (int j = 0; j < request.next().size(); j++) {
                    Next next = request.next().get(j);
                    query(next.query(), requestAt.part("next").index(j).part("query"), before, "the next "
                            + next.name() + of);
                    seen = seen.with(List.of(next.name()));
                }
            }
            steps(journey.steps(), at, seen);
            return;
        }
        InBrowser browser = journey.inBrowser();
        fetch(browser.fetch(), at, scope, "the fetcher" + of);
        template(browser.url(), at, "url", scope, "the URL" + of);
        for (int i = 0; i < browser.steps().size(); i++) {
            StepAddress step = at.part("browserSteps").index(i);
            String what = " of the step " + (i + 1) + of;
            switch (browser.steps().get(i)) {
                case GoTo(var url) -> template(url, step, "url", scope, "the URL" + what);
                case TypeSecret(var target, _) -> query(target, step.part("target"), scope, "the selector" + what);
                case Click(var target) -> query(target, step.part("target"), scope, "the selector" + what);
                case SelectOption(var target, var option) -> {
                    query(target, step.part("target"), scope, "the selector" + what);
                    template(option, step, "option", scope, "the option" + what);
                }
                case WaitFor(WaitFor.Url(var url), _) -> template(url, step, "until", scope, "the URL" + what);
                case WaitFor(WaitFor.Text(var text), _) -> template(text, step, "until", scope, "the text" + what);
                case WaitFor(WaitFor.Element(var selector), _) -> query(selector, step.part("until"), scope,
                        "the selector" + what);
                case WaitFor(WaitFor.Redirect(), _) -> {
                    // the issuer's redirect has no value
                }
            }
        }
        steps(journey.steps(), at, scope);
    }

    // a connector: its logins, and the values of its block, which see the specification's parameters only
    private void connector(Connector connector, Scope scope) {
        logins.addAll(connector.logins());
        for (ConnectorValues.Written value : ConnectorValues.of(connector)) {
            template(value.value(), value.at(), null, scope, "the " + value.slot() + " of the line " + value.word()
                    + " of the connector " + connector.id());
        }
    }

    // a crawl's values, which see the specification's parameters only
    private void crawl(Crawl crawl, StepAddress at, Scope scope) {
        if (crawl.login() != null) {
            logins.add(crawl.login());
        }
        String of = " of the crawl " + crawl.id();
        fetch(crawl.fetch(), at, scope, "the fetcher" + of);
        template(crawl.url(), at, "url", scope, "the URL" + of);
        for (int i = 0; i < crawl.within().size(); i++) {
            Within within = crawl.within().get(i);
            StepAddress line = at.part("within").index(i);
            template(within.prefix(), line, "prefix", scope, "a within" + of);
            for (int j = 0; j < within.except().size(); j++) {
                template(within.except().get(j), line.part("except").index(j), null, scope, "an except" + of);
            }
        }
        for (int i = 0; i < crawl.sitemaps().size(); i++) {
            if (crawl.sitemaps().get(i) instanceof SitemapUrl(var url)) {
                template(url, at.part("sitemaps").index(i), null, scope, "a sitemap" + of);
            }
        }
        for (int i = 0; i < crawl.robotsAllow().size(); i++) {
            template(crawl.robotsAllow().get(i), at.part("robotsAllow").index(i), null, scope,
                    "a robots allow" + of);
        }
    }

    // a feed: its start in the function's scope, a request with what it sends; then each page, with the paging value
    // set: its request, its steps, its next and its stop
    private void feed(Feed feed, StepAddress at, Scope scope) {
        if (feed.login() != null) {
            logins.add(feed.login());
        }
        Start start = feed.start();
        StepAddress startAt = at.part("start");
        String of = " of the feed " + feed.id();
        if (start.isRequest()) {
            sending(start.url(), feed.headers(), null, feed.accept(), startAt, scope, "the start" + of);
            signer(feed.signer(), at, SIGNER, scope, "the signer of the start" + of);
            fetch(feed.fetch(), at, scope, "the fetcher of the start" + of);
            query(start.query(), startAt.part("query"), scope, "the start" + of);
        } else {
            template(start.value(), startAt, "value", scope, "the start" + of);
        }
        Scope page = scope.with(List.of(start.name()));
        sending(feed.url(), feed.headers(), null, feed.accept(), at, page, "the feed " + feed.id());
        signer(feed.signer(), at, SIGNER, page, "the signer of the feed " + feed.id());
        fetch(feed.fetch(), at, page, "the fetcher of the feed " + feed.id());
        Scope after = steps(feed.steps(), at, page);
        query(feed.next().query(), at.part("next").part("query"), after, "the next" + of);
        if (feed.stop() != null) {
            query(feed.stop().left(), at.part("stop").part("left"), after, "the stop" + of);
            query(feed.stop().right(), at.part("stop").part("right"), after, "the stop" + of);
        }
        for (int i = 0; i < feed.carry().size(); i++) {
            if (feed.carry().get(i).value() instanceof CarryQuery(var query)) {
                query(query, at.part("carry").index(i).part("query"), after, "the carry" + of);
            }
        }
    }

    // the steps of a function or of a block, in order, the blocks under them with them; the scope after the steps
    private Scope steps(List<Step> steps, StepAddress parent, Scope scope) {
        Scope at = scope;
        for (int i = 0; i < steps.size(); i++) {
            StepAddress step = parent.step(STEPS, i);
            switch (steps.get(i)) {
                case Items items -> items(items, step, at);
                case Call(var target, var arguments) -> {
                    Scope caller = at;
                    arguments.forEach((name, query) -> query(query, step.part("arguments").key(name), caller,
                            "the argument " + name + " of the call of " + target));
                }
                case StoreStep(var key, var values) -> {
                    template(key, step, "key", at, "the key of a store");
                    Scope state = at;
                    values.forEach((name, value) -> template(value, step.part("state").key(name), null, state,
                            "the state " + name + " of a store"));
                }
                case Each(var split, var inner) -> {
                    query(split, step.part("split"), at, "the split of an each");
                    steps(inner, step, at);
                }
                case ProcessStep _ -> at = at.opened();
            }
        }
        return at;
    }

    // an items step: its split and its key are read, then each item with its key and its variables
    private void items(Items items, StepAddress at, Scope scope) {
        query(items.split(), at.part("split"), scope, "the split of the items");
        query(items.key(), at.part(KEY), scope, "the key of the items");
        Scope item = scope.with(List.of(KEY));
        for (Map.Entry<String, Query> variable : items.variables().entrySet()) {
            query(variable.getValue(), at.part("variables").key(variable.getKey()), item,
                    "the variable " + variable.getKey() + " of the items");
            item = item.with(List.of(variable.getKey()));
        }
        steps(items.steps(), at, item);
    }

    private void query(Query query, StepAddress at, Scope scope, String where) {
        Query current = query;
        StepAddress level = at;
        while (current != null) {
            Query input = null;
            switch (current) {
                case LanguageQuery language -> {
                    Scope bindings = scope;
                    StepAddress bindingsAt = level;
                    language.bindings().forEach((name, variable) -> {
                        if (!bindings.has(variable)) {
                            unset(bindingsAt, "bindings", variable, "The variable " + variable + " is read by the"
                                    + " binding $" + name + " of " + where + notSeen);
                        }
                    });
                    input = language.input();
                }
                case Reference(var name) when !scope.has(name) ->
                        unset(level, null, name, "The value " + name + " is read by " + where + notSeen);
                default -> {
                    // the response body, an item stream and a literal read no name
                }
            }
            current = input;
            level = level.part("input");
        }
    }

    private void template(Value value, StepAddress at, String field, Scope scope, String where) {
        reads(Values.names(value), at, field, scope, where);
    }

    private void reads(Collection<String> variables, StepAddress at, String field, Scope scope, String where) {
        for (String variable : variables) {
            if (!scope.has(variable)) {
                unset(at, field, variable, "The variable " + variable + " is read by " + where + notSeen);
            }
        }
    }

    // the first finding of a place and a variable
    private void unset(StepAddress at, String field, String variable, String message) {
        List<Object> place = new ArrayList<>();
        place.add(String.valueOf(at));
        place.add(String.valueOf(field));
        place.add(variable);
        findings.putIfAbsent(place, new Diagnostic(Diagnostic.Severity.ERROR, VariableCodes.UNSET, at, field, null,
                message, null));
    }

    // the names a place sees, and whether a process step before it may have set any other
    private record Scope(Set<String> names, boolean open) {

        Scope {
            names = Set.copyOf(names);
        }

        boolean has(String name) {
            return open || names.contains(name);
        }

        Scope with(Collection<String> more) {
            if (names.containsAll(more)) {
                return this;
            }
            Set<String> all = new LinkedHashSet<>(names);
            all.addAll(more);
            return new Scope(all, open);
        }

        Scope opened() {
            return new Scope(names, true);
        }
    }
}
