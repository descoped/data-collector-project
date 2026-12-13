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
                        .follows(slot("name", "the id of the function"), option(slot(VALUE, "the URL the session"
                                + " of a journey in a browser opens first, which the parameters fill in; one that"
                                + " starts with / is relative to the source's; none for a journey a login of the"
                                + " authorization code grant goes through, and none for a journey by requests")),
                                opens(JOURNEY))
                        .means("A function that prepares what api reads, its steps in the order written, one at a"
                                + " time, then the hand-over: the steps of api on the page or the answer it ends on."
                                + " In a browser, with its fetch with: it opens a browser session at its URL, runs"
                                + " its steps in the browser, then runs its steps on the page as it stands. A"
                                + " journey that a login of the authorization code grant of auth goes through has"
                                + " no URL: its session opens at the issuer's authorization endpoint, the person logs"
                                + " in, and it ends at the issuer's redirect, with no page. By requests, with no URL"
                                + " and no fetch with: its requests in order, each sent as a request of api is, then"
                                + " its steps on the last answer, which see the values its requests read beside the"
                                + " parameters of the specification. It is the start of its specification, its first"
                                + " function, and a specification has one journey at most. A dry run tries no"
                                + " journey.")
                        .codes("model.duplicate-function", "check.no-source", NOT_START, SECRET, URL_CODE, NO_PAGE,
                                MIXED, "syntax.missing")
                        .build(),
                word(GO, JOURNEY, BROWSER_STEP, 1)
                        .follows(keyword("to"), slot(VALUE, "the URL, which the parameters fill in; one that starts"
                                + " with / is relative to the source's"))
                        .means("Opens the URL in the session, and waits until the page has loaded.")
                        .codes("check.no-source", SECRET).build(),
                word(TYPE, JOURNEY, BROWSER_STEP, 1)
                        .follows(slot(QUERY, A_SELECTOR + ": the field, its first match"), keyword("from"),
                                keyword("secret"), slot("raw", "the name of the secret in the worker's secrets"
                                        + " provider"))
                        .means("Types the secret into the first element the selector matches in the top document,"
                                + " never in a frame, as a person types it; never a literal, a parameter, a setting"
                                + " or a call. The secret goes only to a page of an origin the operator binds it to"
                                + " (data.collector.credentials.<name>.origins).")
                        .codes(SELECTOR_NOT_CSS, "model.blank-text").build(),
                word(CLICK, JOURNEY, BROWSER_STEP, 1)
                        .follows(slot(QUERY, A_SELECTOR + ": the element, its first match"))
                        .means("Clicks the first element the selector matches.")
                        .codes(SELECTOR_NOT_CSS).build(),
                word(SELECT, JOURNEY, BROWSER_STEP, 1)
                        .follows(slot(QUERY, A_SELECTOR + ": the select element, its first match"),
                                keyword("option"), slot(VALUE, "the value of the option; not secret"))
                        .means("Chooses the option of the value in the first select element the selector matches.")
                        .codes(SELECTOR_NOT_CSS, SECRET).build(),
                word(WAIT, JOURNEY, BROWSER_STEP, 1)
                        .follows(keyword("for"), choice(List.of(
                                List.of(keyword(URL), slot(VALUE, "the start of the URL of the page, which the"
                                        + " parameters fill in; one that starts with / is relative to the source's")),
                                List.of(keyword(TEXT), slot(VALUE, "a text the page shows; not secret")),
                                List.of(keyword(REDIRECT)),
                                List.of(slot(QUERY, A_SELECTOR + ": an element the page has")))),
                                keyword("up"), keyword("to"), slot("duration", "the longest wait"))
                        .means("Waits until the URL of the page starts with the URL, the page shows the text, or"
                                + " the page has an element the selector matches; or, as the last step in the"
                                + " browser of a journey a login of the authorization code grant goes through, until"
                                + " the browser is sent to the login's redirect URI, which dc catches before it"
                                + " leaves the browser. Past the longest wait the run fails. A person may act"
                                + " meanwhile: approve a login in an app, or type a code.")
                        .codes(SELECTOR_NOT_CSS, SECRET, "check.no-source", "model.out-of-range", REDIRECT_CODE)
                        .build(),
                word(WAIT, JOURNEY_REQUEST, "wait line", 1).once()
                        .follows(keyword("for"), slot(QUERY, "a value of the answer"), slot("comparison", "how the"
                                        + " two compare"), slot(QUERY, "another value of the answer"),
                                keyword(EVERY), slot("duration", "the wait before the request is sent again"),
                                keyword("up"), keyword("to"), slot("duration", "the longest wait"))
                        .means("Sends the request, a get, again after the wait, each time through the limiter of its"
                                + " host, until the comparison of two values of its answer holds, as a stop when of a"
                                + " feed compares them; its next lines then read that answer. Past the longest wait,"
                                + " counted from its first sending, the run fails. The wait is no longer than the"
                                + " longest wait.")
                        .codes("model.out-of-range", WAIT_METHOD, WAIT_EVERY, TIMEOUT).build());
        return new Feature(NAME, VERSION, Feature.Kind.DOMAIN, "A journey that prepares what api reads",
                "A journey: a function that prepares what api reads, step by step, each on what the step before"
                        + " left, in a browser session that walks a path of a web site's pages, logged in, perhaps"
                        + " with a person there to approve, or by requests that make and wait for what api then"
                        + " reads, such as an export job; then it hands over to the steps of api, which store from"
                        + " the page or the answer it ends on.",
                List.of(ApiFeature.NAME), null, blocks(), List.of(), words, takes(), List.of(),
                List.of(), List.of(), List.of(), codes());
    }

    // api's fetch, the fetcher of the session; api's request words, the requests of a journey by requests and their
    // lines; and api's steps, which run on the page or the answer after the journey's own steps
    private static List<Feature.Taken> takes() {
        List<Feature.Taken> taken = new ArrayList<>();
        taken.add(new Feature.Taken(ApiFeature.NAME, ApiFeature.fetchWith(JOURNEY, "fetcher", 0)
                .means("The fetcher whose browser session the journey runs in, with its options: one that offers"
                        + " sessions; required in a journey in a browser, and none in a journey by requests. It is"
                        + " given the journey's URL and its steps, one at a time; the browser follows its own"
                        + " redirects, behind the operator's egress filter. A journey through it has no login and no"
                        + " signer.")
                .codes("fetch.unknown", "fetch.options", NO_SESSIONS, "model.duplicate-argument", MIXED).build()));
        for (String method : ApiFeature.METHODS) {
            taken.add(new Feature.Taken(ApiFeature.NAME, word(method, JOURNEY, JOURNEY_REQUEST, 1)
                    .follows(slot(VALUE, "the URL, which the parameters and the values of the requests before it"
                            + " fill in; one that starts with / is relative to the source's"), opens(JOURNEY_REQUEST))
                    .means("A request of a journey by requests, sent in order with the others, as a request of api"
                            + " is sent: through the limiter of its host, its redirects followed one hop at a time,"
                            + " each credential only to the origins it is bound to. It has no name. The last request's"
                            + " answer is the one the steps of the journey run on.")
                    .codes(MIXED, "check.no-source", "check.not-for-host").build()));
        }
        for (Word line : ApiFeature.loginRequestLines(JOURNEY_REQUEST)) {
            taken.add(new Feature.Taken(ApiFeature.NAME, line));
        }
        taken.add(new Feature.Taken(ApiFeature.NAME, word("next", JOURNEY_REQUEST, "next line", 1)
                .follows(slot("name", "the name of the value"), sign("="), slot(QUERY, "the value, read from the"
                        + " answer"), option(choice(List.of(sign("+")), List.of(sign("-"))),
                        slot("number", "a whole number of 0 or more")))
                .means("A value of the journey, read from the answer of its request once its wait, if any, holds;"
                        + " the requests after it and the steps of the journey see it. It is kept with what the"
                        + " journey has done, so it reads the answer only, never a secret, a setting or a call.")
                .codes("model.duplicate-next", "check.name-taken", "check.reserved-name", SECRET).build()));
        taken.add(new Feature.Taken(ApiFeature.NAME, word("restart", JOURNEY, "restart line", 2).once()
                .follows(keyword("when"), keyword("status"), repeat(slot("number", "a status, a 4xx or a 5xx")))
                .means("The statuses with which the source refuses the first request a journey by requests sends"
                        + " after what an earlier run of it left, such as a job that expired. Such an answer starts"
                        + " the journey over at its first request, in a new pass. A second refusal in a run fails"
                        + " it.")
                .codes("check.restart-status").build()));
        for (Word step : ApiFeature.steps(JOURNEY, 3)) {
            taken.add(new Feature.Taken(ApiFeature.NAME, step));
        }
        return List.copyOf(taken);
    }

    private static List<Block> blocks() {
        return List.of(new Block(JOURNEY, "the journey", "In a browser: the fetcher of the session, then the steps that"
                        + " run in the browser in the order written; by requests: the requests in the order written;"
                        + " then the steps of api that run on the page or the answer the journey ends on.",
                        List.of("the fetcher", "the steps of the browser, or the requests", "the restart line of a"
                                + " journey by requests", "the steps on the page or the answer"), null, List.of()),
                new Block(JOURNEY_REQUEST, "the request of the journey", "The lines of a request of a journey, the"
                        + " login it uses among them, then the values it reads and what its answer is waited for.",
                        List.of("the request lines", "the next and wait lines"), null, List.of()));
    }

    private static List<DiagnosticCode> codes() {
        return List.of(
                new DiagnosticCode("model.duplicate-function", "Two functions with the same id."),
                new DiagnosticCode("model.out-of-range", "A wait for whose longest wait is zero or too long."),
                new DiagnosticCode("model.blank-text", "The blank name of the secret of a type."),
                new DiagnosticCode("check.no-source", "A URL written with / first in a specification without a"
                        + " source."),
                new DiagnosticCode(NOT_START, "A journey that is not the start of its specification, its first"
                        + " function: a run opens one browser, at its start, what a journey by requests does is"
                        + " where the run starts from, and a specification has one journey at most."),
                new DiagnosticCode(MIXED, "A journey with both steps in the browser, a URL or a fetch with, and"
                        + " requests: a journey walks in a browser or by requests."),
                new DiagnosticCode(WAIT_METHOD, "A wait for on a request of a journey that is not a get: a post, a put"
                        + " or a delete sent again does again what it does, such as make a job."),
                new DiagnosticCode(WAIT_EVERY, "A wait for whose wait between two sendings is longer than its longest"
                        + " wait."),
                new DiagnosticCode(TIMEOUT, "At the run: a wait for whose comparison does not hold within its longest"
                        + " wait, or a step in the browser that does not end within its deadline."),
                new DiagnosticCode("model.duplicate-next", "Two next lines of one journey with the same name."),
                new DiagnosticCode("check.name-taken", "A next value of a journey named as a parameter of the"
                        + " specification."),
                new DiagnosticCode("check.reserved-name", "key as the name of a next value of a journey."),
                new DiagnosticCode("check.not-for-host", "A request of a journey whose URL, as its text says, goes"
                        + " to an origin its login or its signer is not for."),
                new DiagnosticCode(SELECTOR_NOT_CSS, "A selector of a type, a click, a select or a wait for that is"
                        + " not one query of css: the browser evaluates it."),
                new DiagnosticCode(SECRET, "A URL of a journey in a browser, the option of a select or the text of"
                        + " a wait for that reads a secret, a setting or a call, directly, through a parameter or"
                        + " through the source's URL: only a type takes a secret, and only from secret. A next of a"
                        + " journey by requests that reads a name that does: its values are kept."),
                new DiagnosticCode(NO_SESSIONS, "A journey whose fetcher offers no browser sessions."),
                new DiagnosticCode(URL_CODE, "A journey in a browser without a URL that no login of the"
                        + " authorization code grant goes through, or one with a URL that such a login goes through:"
                        + " its session opens at the issuer's authorization endpoint."),
                new DiagnosticCode(REDIRECT_CODE, "A wait for redirect that is not the last step in the browser of"
                        + " a journey a login of the authorization code grant goes through, or such a journey whose"
                        + " last step in the browser is not one."),
                new DiagnosticCode(NO_PAGE, "A step on the page other than a call without arguments in a journey"
                        + " a login of the authorization code grant goes through: it ends at the issuer's redirect,"
                        + " and has no page."),
                new DiagnosticCode("fetch.unknown", "A fetch with that names http, or a name that is not a"
                        + " fetcher dc has."),
                new DiagnosticCode("fetch.options", "A fetch with whose options its fetcher does not take."));
    }
}
