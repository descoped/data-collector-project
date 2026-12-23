package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.CarryQuery;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.SpecCodes;

import java.nio.charset.Charset;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The limits of dc that a model of a specification can go past although its records fit together: what the engine
 * cannot run. Each finding is an error with a code of {@link LimitCodes}, but the first, whose code is
 * {@link SpecCodes#NOT_IN_USES}:
 * <ul>
 *   <li>a query names a language the uses line does not name (the features it names are those dc has,
 *       {@link QueryLanguages}); a query of a language that reads the
 *       document has an input; a query of a language that reads its input, such as a regular expression, has none; a
 *       query of a language that takes no bindings has some;</li>
 *   <li>a get or a delete has a body; a request that is not a get has a retry; the time between the tries of a retry
 *       is not a whole number, that an {@code int} holds, of one time unit;</li>
 *   <li>a range of an accept holds no status code dc knows; a part of a multipart body names a charset the JDK does
 *       not have.</li>
 * </ul>
 * Every function and every login is looked at, reached from the start function or not; a request of a login as a
 * request function is. The order of the findings: each login by requests, its requests in order, each with its
 * accepts, its next lines, its expires, its body and its retry; then each function in the order of the model; in a
 * request its accepts, its next steps, its steps in order, its body and its retry. An address is in the model's terms,
 * as {@link io.descoped.dc.api.plan.ModelChecks} gives it. No message shows the text of a template, a call or a
 * query.
 * <p>
 * The limits rely on a checked model: every next step is directly in its function. They are a pure function of the
 * model and the query languages, and visit each record of the model once.
 */
final class ModelLimits {

    private static final String INPUT = "input";
    private static final String STEPS = "steps";
    private static final String SPLIT = "split";
    private static final String BODY = "body";
    private static final String VARIABLES = "variables";
    // the units a duration is given in, the largest first; every duration is a whole number of the last
    private static final List<ChronoUnit> UNITS = List.of(ChronoUnit.HOURS, ChronoUnit.MINUTES, ChronoUnit.SECONDS,
            ChronoUnit.MILLIS, ChronoUnit.MICROS, ChronoUnit.NANOS);

    private final QueryLanguages languages;
    private final Set<String> uses;
    private final LanguageFeatures features;
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    private ModelLimits(QueryLanguages languages, Set<String> uses, LanguageFeatures features) {
        this.languages = languages;
        this.uses = uses;
        this.features = features;
    }

    /**
     * Finds what in a checked model goes past the limits of dc.
     *
     * @param model     the model, which the checks on the model found no error in
     * @param languages the query languages dc has
     * @param features  the features dc has, which say what a name of the wrong kind is
     * @return the errors, in the order the type's description gives; empty when there is none
     */
    static List<Diagnostic> check(Specification model, QueryLanguages languages, LanguageFeatures features) {
        ModelLimits limits = new ModelLimits(languages, model.uses().keySet(), features);
        model.logins().forEach(limits::login);
        for (Function function : model.functions().values()) {
            switch (function) {
                case Request request -> limits.request(request);
                case Feed feed -> limits.feed(feed);
                // a crawl has no body and no retry, and one query: the region of the links it follows, of a
                // language the uses line names; its other checks are CrawlChecks'
                case Crawl crawl when crawl.follow() != null && crawl.follow().region() != null ->
                        limits.query(crawl.follow().region(), StepAddress.of(crawl.id()).part("follow")
                                .part("region"));
                case Crawl _ -> {
                    // a crawl that follows no region of its pages has no query
                }
                case Journey journey -> limits.journey(journey);
                case Connector _ -> {
                    // a connector's block holds no query, body or retry
                }
            }
        }
        if (model.source() != null) {
            for (Map.Entry<String, Limits> block : blocks(model.source()).entrySet()) {
                List<Cost> costs = block.getValue().costs();
                for (int i = 0; i < costs.size(); i++) {
                    limits.costQuery(costQuery(costs.get(i)), block.getKey() + ".costs[" + i + "]");
                }
            }
        }
        return List.copyOf(limits.diagnostics);
    }

    /**
     * The blocks of limits of a source, by their field: {@code source.limits} and each
     * {@code source.limitsFor[i].limits}.
     *
     * @param source the source
     * @return the blocks, in the order written
     */
    static Map<String, Limits> blocks(Source source) {
        Map<String, Limits> blocks = new LinkedHashMap<>();
        if (source.limits() != null) {
            blocks.put("source.limits", source.limits());
        }
        for (int i = 0; i < source.limitsFor().size(); i++) {
            blocks.put("source.limitsFor[" + i + "].limits", source.limitsFor().get(i).limits());
        }
        return blocks;
    }

    /**
     * The query a cost line reads its answer with.
     *
     * @param cost the line
     * @return the query, or {@code null} when it reads none
     */
    static Query costQuery(Cost cost) {
        return switch (cost.reading()) {
            case Cost.PerItem perItem -> perItem.query();
            case Cost.Told(Cost.BodyNumber number) -> number.query();
            case null, default -> null;
        };
    }

    // the query of a cost line: of a language the uses line names, which reads the answer, or the query before it;
    // it has no address, and is reported at the cost line's field
    private void costQuery(Query query, String field) {
        if (!(query instanceof LanguageQuery language)) {
            return;
        }
        QueryLanguage provider = uses.contains(language.language()) ? languages.find(language.language()) : null;
        if (provider == null) {
            error(SpecCodes.NOT_IN_USES, null, field, "A query in " + language.language() + ": "
                    + features.whyNot(language.language(), Feature.Kind.QUERY_LANGUAGE));
            return;
        }
        if (!provider.readsInput() && language.input() != null) {
            error(LimitCodes.INPUT_NOT_TAKEN, null, field, "A " + language.language()
                    + " query reads the current document and takes no input");
        }
        if (provider.readsInput() && language.input() == null) {
            error(LimitCodes.INPUT_MISSING, null, field,
                    "A " + provider.title() + " reads the result of a query before it, and has none");
        }
        if (language.input() != null) {
            costQuery(language.input(), field);
        }
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }

    private void request(Request request) {
        StepAddress at = StepAddress.of(request.id());
        accepts(request.accept(), at);
        steps(request.steps(), at);
        sending(request.method(), request.body(), request.retry(), at);
    }

    // a feed: its accepts, the query of its start, its steps, its next and its stop, and its retry, as a get's
    private void feed(Feed feed) {
        StepAddress at = StepAddress.of(feed.id());
        accepts(feed.accept(), at);
        if (feed.start().isRequest()) {
            query(feed.start().query(), at.part("start").part("query"));
        }
        steps(feed.steps(), at);
        query(feed.next().query(), at.part("next").part("query"));
        if (feed.stop() != null) {
            query(feed.stop().left(), at.part("stop").part("left"));
            query(feed.stop().right(), at.part("stop").part("right"));
        }
        for (int i = 0; i < feed.carry().size(); i++) {
            if (feed.carry().get(i).value() instanceof CarryQuery(var query)) {
                query(query, at.part("carry").index(i).part("query"));
            }
        }
        retry(feed.retry(), at);
    }

    // a journey: in a browser, the selector of each step in the browser, of a language the uses line names
    // (JourneyChecks says it is css); by requests, each request as a request of a login: its accepts, its next lines,
    // its wait, what it sends; then its steps on the page or the answer, as a request's
    private void journey(Journey journey) {
        StepAddress at = StepAddress.of(journey.id());
        switch (journey.walk()) {
            case InBrowser browser -> {
                for (int i = 0; i < browser.steps().size(); i++) {
                    StepAddress step = at.part("browserSteps").index(i);
                    switch (browser.steps().get(i)) {
                        case TypeSecret(var target, _) -> query(target, step.part("target"));
                        case Click(var target) -> query(target, step.part("target"));
                        case SelectOption(var target, _) -> query(target, step.part("target"));
                        case WaitFor(WaitFor.Element(var selector), _) -> query(selector, step.part("until"));
                        default -> {
                            // a go to and a wait for a URL or a text have no query
                        }
                    }
                }
            }
            case ByRequests requests -> {
                for (int i = 0; i < requests.requests().size(); i++) {
                    JourneyRequest request = requests.requests().get(i);
                    StepAddress requestAt = at.part("requests").index(i);
                    accepts(request.accept(), requestAt);
                    for (int j = 0; j < request.next().size(); j++) {
                        query(request.next().get(j).query(), requestAt.part("next").index(j).part("query"));
                    }
                    if (request.until() != null) {
                        query(request.until().left(), requestAt.part("until").part("left"));
                        query(request.until().right(), requestAt.part("until").part("right"));
                    }
                    sending(request.method(), request.body(), request.retry(), requestAt);
                }
            }
        }
        steps(journey.steps(), at);
    }

    // each request of a login by requests as a request function: its accepts, its next lines, its expires, what it
    // sends; an oauth login sends what dc makes, which goes past no limit
    private void login(Login login) {
        if (!(login instanceof RequestLogin requests)) {
            return;
        }
        for (int i = 0; i < requests.requests().size(); i++) {
            LoginRequest request = requests.requests().get(i);
            StepAddress at = StepAddress.login(login.id()).part("requests").index(i);
            accepts(request.accept(), at);
            for (int j = 0; j < request.next().size(); j++) {
                query(request.next().get(j).query(), at.part("next").index(j).part("query"));
            }
            if (request.expires() != null) {
                query(request.expires(), at.part("expires"));
            }
            sending(request.method(), request.body(), request.retry(), at);
        }
    }

    // the body and the retry of a request
    private void sending(Method method, RequestBody body, Retry retry, StepAddress at) {
        if ((method == Method.GET || method == Method.DELETE) && body != null) {
            error(LimitCodes.BODY_NOT_SENT, at, BODY, "A " + method + " sends no body");
        }
        if (method != Method.GET && retry != null) {
            error(LimitCodes.RETRY_NOT_TAKEN, at, "retry", "Only a get is retried while a status lasts");
        }
        if (method == Method.GET) {
            retry(retry, at);
        } else if (method != Method.DELETE && body instanceof Multipart multipart) {
            charsets(multipart, at.part(BODY).part("parts"));
        }
    }

    // each accept's when query; every status code of its ranges is one dc takes
    private void accepts(List<Accept> accepts, StepAddress at) {
        for (int i = 0; i < accepts.size(); i++) {
            Accept accept = accepts.get(i);
            if (accept.when() != null) {
                query(accept.when().query(), at.part("accept").index(i).part("when").part("query"));
            }
        }
    }

    private void steps(List<Step> steps, StepAddress parent) {
        for (int i = 0; i < steps.size(); i++) {
            StepAddress at = parent.step(STEPS, i);
            switch (steps.get(i)) {
                case Items items -> items(items, at);
                case Call call -> call(call, at);
                case Each(var split, var inner) -> {
                    query(split, at.part(SPLIT));
                    steps(inner, at);
                }
                default -> {
                    // the other steps hold no query
                }
            }
        }
    }

    private void items(Items items, StepAddress at) {
        query(items.split(), at.part(SPLIT));
        query(items.key(), at.part("key"));
        items.variables().forEach((name, query) -> query(query, at.part(VARIABLES).key(name)));
        steps(items.steps(), at);
    }

    private void call(Call call, StepAddress at) {
        call.arguments().forEach((name, query) -> query(query, at.part("arguments").key(name)));
    }

    private void query(Query query, StepAddress address) {
        switch (query) {
            case LanguageQuery language -> language(language, address);
            default -> {
                // the response body, the items of a stream, a name and a literal have nothing to go past
            }
        }
    }

    // a language that reads the document takes no input, one that reads its input must have one; a language that
    // takes no bindings has none
    private void language(LanguageQuery query, StepAddress address) {
        // the features of the uses line are those dc has: a language it names is one dc has
        QueryLanguage language = uses.contains(query.language()) ? languages.find(query.language()) : null;
        if (language == null) {
            error(SpecCodes.NOT_IN_USES, address, "language", "A query in " + query.language() + ": "
                    + features.whyNot(query.language(), Feature.Kind.QUERY_LANGUAGE));
            return;
        }
        if (!language.readsInput() && query.input() != null) {
            error(LimitCodes.INPUT_NOT_TAKEN, address, INPUT, "A " + query.language()
                    + " query reads the current document and takes no input");
        }
        if (language.readsInput() && query.input() == null) {
            error(LimitCodes.INPUT_MISSING, address, INPUT,
                    "A " + language.title() + " reads the result of a query before it, and has none");
        }
        if (!language.takesBindings() && !query.bindings().isEmpty()) {
            error(LimitCodes.BINDINGS_NOT_TAKEN, address, "bindings", "A " + language.title()
                    + " takes no bindings");
        }
        if (language.readsInput() && query.input() != null) {
            query(query.input(), address.part(INPUT));
        }
    }

    private void retry(Retry retry, StepAddress at) {
        if (retry != null && !isWholeAmount(retry.every())) {
            error(LimitCodes.OUT_OF_RANGE, at.part("retry"), "every",
                    "The retry interval is larger than a whole number of one time unit can represent");
        }
    }

    // whether a duration is a whole amount, that an int holds, of the largest unit it is a whole number of
    static boolean isWholeAmount(Duration duration) {
        for (ChronoUnit unit : UNITS) {
            Duration one = Duration.of(1, unit);
            try {
                long amount = duration.dividedBy(one);
                if (one.multipliedBy(amount).equals(duration)) {
                    return amount <= Integer.MAX_VALUE;
                }
            } catch (ArithmeticException _) {
                // too many of the unit for a long: too many for an int as well
                return false;
            }
        }
        // not reached: every duration is a whole number of nanoseconds
        return false;
    }

    // a part without a charset is UTF-8
    private void charsets(Multipart multipart, StepAddress at) {
        for (int i = 0; i < multipart.parts().size(); i++) {
            String name = multipart.parts().get(i).charset();
            if (name != null && !isCharset(name)) {
                error(LimitCodes.UNKNOWN_CHARSET, at.index(i), "charset", "The charset " + name + " is not known");
            }
        }
    }

    private static boolean isCharset(String name) {
        try {
            Charset.forName(name);
            return true;
        } catch (IllegalArgumentException _) {
            return false;
        }
    }
}
