package io.descoped.dc.core.compile;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Step;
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
import java.util.List;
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
 *       not have;</li>
 *   <li>a claim of an identity is named as one of the identity's fields.</li>
 * </ul>
 * Every function and every login is looked at, reached from the start function or not; a request of a login as a
 * request function is. The order of the findings: the identities first, then each login, its requests in order,
 * each with its accepts, its next lines, its expires, its body and its retry; then each function in the order of the
 * model; in a request its accepts, its next steps, its steps in order, its body and its retry. An address is in the model's terms, as {@link io.descoped.dc.api.plan.ModelChecks} gives
 * it; a finding about an identity has none. No message shows the text of a template, a call or a query.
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
    private static final Set<String> FIELD_CLAIMS = Set.of("issuer", "audience", "scope", "timeToLiveInSeconds");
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
        model.identities().forEach(limits::identity);
        model.logins().forEach(limits::login);
        for (Function function : model.functions().values()) {
            switch (function) {
                case Request request -> limits.request(request);
                case Feed feed -> limits.feed(feed);
            }
        }
        return List.copyOf(limits.diagnostics);
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }

    // a claim may not have the name of a field of the identity
    private void identity(JwtIdentity identity) {
        identity.claims().keySet().stream().filter(FIELD_CLAIMS::contains).forEach(name ->
                error(LimitCodes.RESERVED_NAME, null, "identities[" + identity.id() + "]:claims[" + name + "]",
                        "The claim " + name + " of the identity " + identity.id() + " is one of its fields"));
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
        retry(feed.retry(), at);
    }

    // each request of a login as a request function: its accepts, its next lines, its expires, what it sends
    private void login(Login login) {
        for (int i = 0; i < login.requests().size(); i++) {
            LoginRequest request = login.requests().get(i);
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
            error(LimitCodes.RETRY_NOT_TAKEN, at, "retry", "Only a get retries while a status lasts");
        }
        if (method == Method.GET) {
            retry(retry, at);
        } else if (method != Method.DELETE && body instanceof Multipart multipart) {
            charsets(multipart, at.part(BODY).part("parts"));
        }
    }

    // each accept's when query, then its ranges
    private void accepts(List<Accept> accepts, StepAddress at) {
        for (int i = 0; i < accepts.size(); i++) {
            Accept accept = accepts.get(i);
            StepAddress acceptAt = at.part("accept").index(i);
            if (accept.when() != null) {
                query(accept.when().query(), acceptAt.part("when").part("query"));
            }
            for (StatusRange range : accept.codes()) {
                if (HttpStatus.range(range.from(), range.to()).isEmpty()) {
                    error(LimitCodes.UNKNOWN_STATUS, acceptAt, "codes", "The range " + range.from() + ".."
                            + range.to() + " holds no status code dc knows");
                }
            }
        }
    }

    private void steps(List<Step> steps, StepAddress parent) {
        for (int i = 0; i < steps.size(); i++) {
            StepAddress at = parent.step(STEPS, i);
            switch (steps.get(i)) {
                case Items items -> items(items, at);
                case Call call -> call(call, at);
                case Each each -> {
                    query(each.split(), at.part(SPLIT));
                    steps(each.steps(), at);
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
                    + features.whyNot(query.language(), Feature.Kind.QUERY_LANGUAGE, uses));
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
                    "The time between tries is more than a whole number of one time unit holds");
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
            } catch (ArithmeticException e) {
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
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
