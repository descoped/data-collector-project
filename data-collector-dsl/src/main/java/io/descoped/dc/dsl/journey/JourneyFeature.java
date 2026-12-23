package io.descoped.dc.dsl.journey;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.api.ApiGrammar;
import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;

import java.util.ArrayList;
import java.util.List;

import static io.descoped.dc.dsl.language.Part.choice;
import static io.descoped.dc.dsl.language.Part.keyword;
import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.option;
import static io.descoped.dc.dsl.language.Part.repeat;
import static io.descoped.dc.dsl.language.Part.sign;
import static io.descoped.dc.dsl.language.Part.slot;
import static io.descoped.dc.dsl.language.WordBuilder.word;

/**
 * The feature {@code journey 1}: the steps that prepare what {@code api} reads, in the order written, each on what the
 * step before left, then the hand-over to {@code api}'s steps. A journey walks in a browser, as a person walks a web
 * site, perhaps with the person there to approve a login: it opens a browser session at its URL through a fetcher that
 * offers sessions, runs its steps in the browser (go to a URL, type a secret into a field, click, choose an option,
 * wait for the page), then runs {@code api}'s steps on the page as it stands. Or it walks by requests, with no
 * browser: its requests in order, each sent as {@code api} sends a request, perhaps again until its answer says so
 * ({@code wait for}), each reading values of the journey from its answer ({@code next}), then {@code api}'s steps on
 * the last answer, which see the journey's values. It builds on {@code api}: the source and its limits are
 * {@code api}'s, and its blocks take {@code api}'s {@code fetch} line, the fetcher of the session, {@code api}'s
 * request words and {@code api}'s steps, so a text with a journey names {@code api} too. Its selectors are queries of
 * {@code css}, which the browser evaluates. {@code auth} adds {@code auth name from journey}, a login whose session is
 * the cookies a journey in a browser ends with, and the {@code auth} line of a journey's request.
 */
public final class JourneyFeature {

    /**
     * The name of the feature.
     */
    public static final String NAME = "journey";

    /**
     * The version of the feature.
     */
    public static final Version VERSION = Version.of(1);

    /**
     * The word of a journey, and the name of its block.
     */
    public static final String JOURNEY = "journey";

    /**
     * The word of a step that opens a URL in the session: <code>go to "/konto"</code>.
     */
    public static final String GO = "go";

    /**
     * The word of a step that types a secret into a field: <code>type css '#ssn' from secret 'bank.ssn'</code>.
     */
    public static final String TYPE = "type";

    /**
     * The word of a step that clicks an element: <code>click css 'button[type=submit]'</code>.
     */
    public static final String CLICK = "click";

    /**
     * The word of a step that chooses an option of a {@code select} element: <code>select css '#lang' option
     * "nb"</code>.
     */
    public static final String SELECT = "select";

    /**
     * The word of a step that waits for the page: <code>wait for url "/oversikt" up to 2m</code>.
     */
    public static final String WAIT = "wait";

    /**
     * The keyword after {@code wait for} of a wait for the URL of the page.
     */
    public static final String URL = "url";

    /**
     * The keyword after {@code wait for} of a wait for a text of the page.
     */
    public static final String TEXT = "text";

    /**
     * The keyword after {@code wait for} of a wait for the issuer's redirect of a login of the authorization code
     * grant.
     */
    public static final String REDIRECT = "redirect";

    /**
     * The group of the steps that run in the browser.
     */
    public static final String BROWSER_STEP = "browser step";

    /**
     * The block of a request of a journey by requests, and the group of the method words that start one.
     */
    public static final String JOURNEY_REQUEST = "journey-request";

    /**
     * The keyword of a wait for an answer between its comparison and the wait between two sendings.
     */
    public static final String EVERY = "every";

    // the codes of journey, as data-collector-core names them: this module depends on nothing but the JDK
    private static final String NOT_START = "journey.not-start";
    private static final String SELECTOR_NOT_CSS = "journey.selector-not-css";
    private static final String SECRET = "journey.secret";
    private static final String NO_SESSIONS = "journey.no-sessions";
    private static final String URL_CODE = "journey.url";
    private static final String REDIRECT_CODE = "journey.redirect";
    private static final String NO_PAGE = "journey.no-page";
    private static final String TIMEOUT = "journey.timeout";
    private static final String MIXED = "model.journey-mixed";
    private static final String WAIT_METHOD = "journey.wait-method";
    private static final String WAIT_EVERY = "journey.wait-every";

    private static final String VALUE = "value";
    private static final String QUERY = "query";
    private static final String A_SELECTOR = "a css query, which the browser evaluates";

    /**
     * The feature.
     */
    public static final Feature FEATURE = feature();

    // the grammar and the printing are package-private: the module's code gets them through the core's seam
    static {
        Features.install(NAME, (parser, handles) -> {
            JourneyGrammar grammar = new JourneyGrammar(parser, (ApiGrammar) handles.get(ApiFeature.NAME));
            return new Features.Built(grammar, grammar);
        }, new JourneyPrinting());
    }

    private JourneyFeature() {
    }

    private static Feature feature() {
        List<Word> words = List.of(
                word(JOURNEY, CoreFeature.SPECIFICATION, CoreFeature.FUNCTION_GROUP, 2)
                        .follows(slot("name", "the id of the function"), option(slot(VALUE, "the URL a browser "
                                + "journey's session opens first; parameters are substituted, and a URL that starts "
                                + "with / is relative to the source's. Omitted for a journey that a login of the "
                                + "authorization code grant goes through, and for a journey by requests")),
                                opens(JOURNEY))
                        .means("A function that prepares the data api reads: it runs its steps in the order written, "
                                + "one at a time, then hands over to api's steps, which run on the final page or "
                                + "response. A browser journey, with its fetch with line, opens a browser session at "
                                + "its URL, runs its browser steps, then runs its api steps on the current page. A "
                                + "journey that a login of the authorization code grant of auth goes through has no "
                                + "URL: its session opens at the issuer's authorization endpoint, the person logs in, "
                                + "and it ends at the issuer's redirect, with no page. A journey by requests has no "
                                + "URL and no fetch with: it sends its requests in order, each as an api request is "
                                + "sent, then runs its api steps on the last response, which can use the values its "
                                + "requests read and the parameters of the specification. A journey is the start of "
                                + "its specification, its first function, and a specification has at most one. A dry "
                                + "run does not run a journey.")
                        .codes("model.duplicate-function", "check.no-source", NOT_START, SECRET, URL_CODE, NO_PAGE,
                                MIXED, "syntax.missing")
                        .build(),
                word(GO, JOURNEY, BROWSER_STEP, 1)
                        .follows(keyword("to"), slot(VALUE, "the URL; parameters are substituted, and a URL that "
                                + "starts with / is relative to the source's"))
                        .means("Opens the URL in the session and waits until the page has loaded.")
                        .codes("check.no-source", SECRET).build(),
                word(TYPE, JOURNEY, BROWSER_STEP, 1)
                        .follows(slot(QUERY, A_SELECTOR + ": the field, its first match"), keyword("from"),
                                keyword("secret"), slot("raw", "the name of the secret in the worker's secrets"
                                        + " provider"))
                        .means("Types the secret, with keyboard input, into the first element the selector matches in "
                                + "the top document, never in a frame. The value is never a literal, a parameter, a "
                                + "setting or a call. dc types the secret only into a page of an origin the operator "
                                + "binds it to (data.collector.credentials.<name>.origins).")
                        .codes(SELECTOR_NOT_CSS, "model.blank-text").build(),
                word(CLICK, JOURNEY, BROWSER_STEP, 1)
                        .follows(slot(QUERY, A_SELECTOR + ": the element, its first match"))
                        .means("Clicks the first element the selector matches.")
                        .codes(SELECTOR_NOT_CSS).build(),
                word(SELECT, JOURNEY, BROWSER_STEP, 1)
                        .follows(slot(QUERY, A_SELECTOR + ": the select element, its first match"),
                                keyword("option"), slot(VALUE, "the value of the option; not secret"))
                        .means("Selects the option with the value in the first select element the selector matches.")
                        .codes(SELECTOR_NOT_CSS, SECRET).build(),
                word(WAIT, JOURNEY, BROWSER_STEP, 1)
                        .follows(keyword("for"), choice(List.of(
                                List.of(keyword(URL), slot(VALUE, "the prefix of the page URL; parameters are "
                                        + "substituted, and a URL that starts with / is relative to the source's")),
                                List.of(keyword(TEXT), slot(VALUE, "a string the page displays; not secret")),
                                List.of(keyword(REDIRECT)),
                                List.of(slot(QUERY, A_SELECTOR + ": an element on the page")))),
                                keyword("up"), keyword("to"), slot("duration", "the timeout"))
                        .means("Waits until the page URL starts with the URL, the page displays the string, or the "
                                + "page contains an element the selector matches. As the last browser step of a "
                                + "journey that a login of the authorization code grant goes through, wait for "
                                + "redirect waits until the browser is redirected to the login's redirect URI, which "
                                + "dc intercepts before it leaves the browser. The run fails when the timeout expires. "
                                + "A person may act during the wait, such as approving a login in an app or entering a "
                                + "code.")
                        .codes(SELECTOR_NOT_CSS, SECRET, "check.no-source", "model.out-of-range", REDIRECT_CODE)
                        .build(),
                word(WAIT, JOURNEY_REQUEST, "wait line", 1).once()
                        .follows(keyword("for"), slot(QUERY, "a value from the response"), slot("comparison", "the "
                                        + "comparison operator"), slot(QUERY, "another value from the response"),
                                keyword(EVERY), slot("duration", "the interval before the request is sent again"),
                                keyword("up"), keyword("to"), slot("duration", "the timeout"))
                        .means("Sends the request, a get, again after each interval, each time through its host's rate "
                                + "limiter, until the comparison of two values in its response holds, as a feed's stop "
                                + "when compares them; the next lines then read that response. The run fails when the "
                                + "timeout, counted from the first request, expires. The interval is at most the "
                                + "timeout.")
                        .codes("model.out-of-range", WAIT_METHOD, WAIT_EVERY, TIMEOUT).build());
        return new Feature(NAME, VERSION, Feature.Kind.DOMAIN, "A journey that prepares the data api reads",
                "Journeys: a function that prepares the data api reads, step by step, each step building on the "
                        + "previous one. It runs either in a browser session, which navigates a web site's pages while "
                        + "logged in, perhaps with a person present to approve the login, or as requests that create "
                        + "and wait for the data, such as an export job. It then hands over to api's steps, which "
                        + "store data from the final page or response.",
                List.of(ApiFeature.NAME), null, blocks(), List.of(), words, takes(), List.of(),
                List.of(), List.of(), List.of(), codes());
    }

    // api's fetch, the fetcher of the session; api's request words, the requests of a journey by requests and their
    // lines; and api's steps, which run on the page or the answer after the journey's own steps
    private static List<Feature.Taken> takes() {
        List<Feature.Taken> taken = new ArrayList<>();
        taken.add(new Feature.Taken(ApiFeature.NAME, ApiFeature.fetchWith(JOURNEY, "fetcher", 0)
                .means("The fetcher that provides the journey's browser session, with its options; it must support "
                        + "sessions. Required in a browser journey and not allowed in a journey by requests. It "
                        + "receives the journey's URL and its steps, one at a time. The browser follows its own "
                        + "redirects, behind the operator's egress filter. A journey with this fetcher has no login "
                        + "and no signer.")
                .codes("fetch.unknown", "fetch.options", NO_SESSIONS, "model.duplicate-argument", MIXED).build()));
        for (String method : ApiFeature.METHODS) {
            taken.add(new Feature.Taken(ApiFeature.NAME, word(method, JOURNEY, JOURNEY_REQUEST, 1)
                    .follows(slot(VALUE, "the URL; parameters and the values of earlier requests are substituted, and "
                            + "a URL that starts with / is relative to the source's"), opens(JOURNEY_REQUEST))
                    .means("A request of a journey by requests, sent in order with the others, as an api request is "
                            + "sent: through its host's rate limiter, with redirects followed one hop at a time, and "
                            + "each credential sent only to the origins it is bound to. It has no name. The journey's "
                            + "api steps run on the last request's response.")
                    .codes(MIXED, "check.no-source", "check.not-for-host").build()));
        }
        for (Word line : ApiFeature.loginRequestLines(JOURNEY_REQUEST)) {
            taken.add(new Feature.Taken(ApiFeature.NAME,
                    ApiFeature.SIGNED.equals(line.word()) ? signedByRequests(line) : line));
        }
        taken.add(new Feature.Taken(ApiFeature.NAME, word("next", JOURNEY_REQUEST, "next line", 1)
                .follows(slot("name", "the name of the value"), sign("="), slot(QUERY, "the value, read from the "
                        + "response"), option(choice(List.of(sign("+")), List.of(sign("-"))),
                        slot("number", "a whole number of 0 or more")))
                .means("A value of the journey, read from the response of its request after its wait, if any, holds; "
                        + "the later requests and the journey's steps can use it. dc persists it with the journey's "
                        + "progress, so it reads only the response, never a secret, a setting or a call.")
                .codes("model.duplicate-next", "check.name-taken", "check.reserved-name", SECRET).build()));
        taken.add(new Feature.Taken(ApiFeature.NAME, word("restart", JOURNEY, "restart line", 2).once()
                .follows(keyword("when"), keyword("status"), repeat(slot("number", "a status code, a 4xx or a 5xx")))
                .means("The status codes with which the source rejects the first request a resumed journey by requests "
                        + "sends using the state of an earlier run, such as an expired job. Such a response restarts "
                        + "the journey at its first request, in a new pass. A second rejection in the same run fails "
                        + "the run.")
                .codes("check.restart-status").build()));
        for (Word step : ApiFeature.steps(JOURNEY, 3)) {
            taken.add(new Feature.Taken(ApiFeature.NAME, step));
        }
        return List.copyOf(taken);
    }

    // api's signed line of a login's request, with what it means in a journey's request: that is sent as a function's
    // request is, so its signer signs for the origin of the source's URL only
    private static Word signedByRequests(Word line) {
        return new Word(line.word(), line.in(), line.group(), line.order(), line.follows(), line.required(),
                line.repeats(), line.excludes(), line.byDefault(), "The request's signer, used instead of the source's;"
                + " the request must target the origin of the source's URL. It is called before each attempt and adds"
                + " the headers that sign the request, after every other header.",
                List.of("check.no-source", "check.not-for-host", "model.duplicate-argument"), line.since());
    }

    private static List<Block> blocks() {
        return List.of(new Block(JOURNEY, "the journey", "In a browser journey: the session's fetcher, then the "
                        + "browser steps in the order written. In a journey by requests: the requests in the order "
                        + "written. Then the api steps that run on the final page or response.",
                        List.of("the fetcher", "the browser steps or the requests", "the restart line of a"
                                + " journey by requests", "the steps on the page or response"), null, List.of()),
                new Block(JOURNEY_REQUEST, "the request of the journey", "The lines of a journey request, including "
                        + "its login, then the values it reads and the condition its response is polled for.",
                        List.of("the request lines", "the next and wait lines"), null, List.of()));
    }

    private static List<DiagnosticCode> codes() {
        return List.of(
                new DiagnosticCode("model.duplicate-function", "Two functions with the same id."),
                new DiagnosticCode("model.out-of-range", "A wait for whose timeout is zero or too long."),
                new DiagnosticCode("model.blank-text", "A type with a blank secret name."),
                new DiagnosticCode("check.no-source", "A URL written with / first in a specification without a"
                        + " source."),
                new DiagnosticCode(NOT_START, "A journey that is not the start of its specification, its first "
                        + "function: a run opens one browser, at its start, a journey by requests is where its run "
                        + "starts, and a specification has at most one journey."),
                new DiagnosticCode(MIXED, "A journey with both browser steps, a URL or a fetch with, and requests: a "
                        + "journey runs either in a browser or as requests."),
                new DiagnosticCode(WAIT_METHOD, "A wait for on a journey request that is not a get: sending a post, a "
                        + "put or a delete again repeats its side effect, such as creating a job."),
                new DiagnosticCode(WAIT_EVERY, "A wait for whose interval is longer than its timeout."),
                new DiagnosticCode(TIMEOUT, "At run time: a wait for whose comparison does not hold before its "
                        + "timeout, or a browser step that does not finish before its deadline."),
                new DiagnosticCode("model.duplicate-next", "Two next lines of one journey with the same name."),
                new DiagnosticCode("check.name-taken", "A next value of a journey with the name of a parameter of the "
                        + "specification."),
                new DiagnosticCode("check.reserved-name", "key as the name of a next value of a journey."),
                new DiagnosticCode("check.not-for-host", "A journey request whose URL, as written, targets an origin "
                        + "its login or its signer is not for."),
                new DiagnosticCode(SELECTOR_NOT_CSS, "A selector of a type, a click, a select or a wait for that is "
                        + "not a single css query: the browser evaluates it."),
                new DiagnosticCode(SECRET, "A URL of a browser journey, the option of a select or the string of a wait "
                        + "for that reads a secret, a setting or a call, directly, through a parameter or through the "
                        + "source's URL: only a type takes a secret, and only with from secret. Also a next of a "
                        + "journey by requests that reads such a name: dc persists its values."),
                new DiagnosticCode(NO_SESSIONS, "A journey whose fetcher does not support browser sessions."),
                new DiagnosticCode(URL_CODE, "A browser journey without a URL that no login of the authorization code "
                        + "grant goes through, or one with a URL that such a login goes through: its session opens at "
                        + "the issuer's authorization endpoint."),
                new DiagnosticCode(REDIRECT_CODE, "A wait for redirect that is not the last browser step of a journey "
                        + "that a login of the authorization code grant goes through, or such a journey whose last "
                        + "browser step is not a wait for redirect."),
                new DiagnosticCode(NO_PAGE, "A page step other than a call without arguments in a journey that a login "
                        + "of the authorization code grant goes through: the journey ends at the issuer's redirect and "
                        + "has no page."),
                new DiagnosticCode("fetch.unknown", "A fetch with that names http, or a name that is not one of dc's "
                        + "fetchers."),
                new DiagnosticCode("fetch.options", "A fetch with line whose options its fetcher does not accept."));
    }
}
