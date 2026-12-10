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
import static io.descoped.dc.dsl.language.Part.slot;
import static io.descoped.dc.dsl.language.WordBuilder.word;

/**
 * The feature {@code journey 1}: a path through a web site in a browser, step by step, as a person walks it, perhaps
 * with the person there to approve a login. A journey is a function that opens a browser session at its URL through a
 * fetcher that offers sessions, runs its steps in the browser (go to a URL, type a secret into a field, click, choose
 * an option, wait for the page), then runs {@code api}'s steps on the page as it stands. It builds on {@code api}: the
 * source and its limits are {@code api}'s, and its block takes {@code api}'s {@code fetch} line, the fetcher of the
 * session, and {@code api}'s steps, so a text with a journey names {@code api} too. Its selectors are queries of
 * {@code css}, which the browser evaluates. {@code auth} adds {@code auth name from journey}, a login whose session is
 * the cookies the journey ends with.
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

    // the codes of journey, as data-collector-core names them: this module depends on nothing but the JDK
    private static final String NOT_START = "journey.not-start";
    private static final String SELECTOR_NOT_CSS = "journey.selector-not-css";
    private static final String SECRET = "journey.secret";
    private static final String NO_SESSIONS = "journey.no-sessions";
    private static final String URL_CODE = "journey.url";
    private static final String REDIRECT_CODE = "journey.redirect";
    private static final String NO_PAGE = "journey.no-page";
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
                                + " opens first, which the parameters fill in; one that starts with / is relative to"
                                + " the source's; none for a journey a login of the authorization code grant goes"
                                + " through")), opens(JOURNEY))
                        .means("A function that opens a browser session at its URL, runs its steps in the browser"
                                + " one at a time, then runs its steps on the page as it stands. It is the start of"
                                + " its specification, its first function: a run opens one browser, at its start."
                                + " A journey that a login of the authorization code grant of auth goes through has"
                                + " no URL: its session opens at the issuer's authorization endpoint, the person logs"
                                + " in, and it ends at the issuer's redirect, with no page.")
                        .codes("model.duplicate-function", "check.no-source", NOT_START, SECRET, URL_CODE, NO_PAGE)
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
                        .build());
        return new Feature(NAME, VERSION, Feature.Kind.DOMAIN, "A journey through a web site",
                "A journey through a web site: a function that opens a browser session, walks a path of the site's"
                        + " pages step by step, logged in, perhaps with a person there to approve, and stores from"
                        + " the page it ends on.",
                List.of(ApiFeature.NAME), null, List.of(block()), List.of(), words, takes(), List.of(),
                List.of(), List.of(), List.of(), codes());
    }

    // api's fetch, the fetcher of the session, and api's steps, which run on the page after the browser's steps
    private static List<Feature.Taken> takes() {
        List<Feature.Taken> taken = new ArrayList<>();
        taken.add(new Feature.Taken(ApiFeature.NAME, ApiFeature.fetchWith(JOURNEY, "fetcher", 0).required()
                .means("The fetcher whose browser session the journey runs in, with its options: one that offers"
                        + " sessions. It is given the journey's URL and its steps, one at a time; the browser follows"
                        + " its own redirects, behind the operator's egress filter. A journey through it has no login and no signer.")
                .codes("fetch.unknown", "fetch.options", NO_SESSIONS, "model.duplicate-argument").build()));
        for (Word step : ApiFeature.steps(JOURNEY, 2)) {
            taken.add(new Feature.Taken(ApiFeature.NAME, step));
        }
        return List.copyOf(taken);
    }

    private static Block block() {
        return new Block(JOURNEY, "the journey", "The fetcher of the session, the steps that run in the browser in"
                + " the order written, then the steps of api that run on the page the browser ends on.",
                List.of("the fetcher", "the steps of the browser", "the steps on the page"), null, List.of());
    }

    private static List<DiagnosticCode> codes() {
        return List.of(
                new DiagnosticCode("model.duplicate-function", "Two functions with the same id."),
                new DiagnosticCode("model.out-of-range", "A wait for whose longest wait is zero or too long."),
                new DiagnosticCode("model.blank-text", "The blank name of the secret of a type."),
                new DiagnosticCode("check.no-source", "A URL written with / first in a specification without a"
                        + " source."),
                new DiagnosticCode(NOT_START, "A journey that is not the start of its specification, its first"
                        + " function: a run opens one browser, at its start, and a specification has one journey at"
                        + " most."),
                new DiagnosticCode(SELECTOR_NOT_CSS, "A selector of a type, a click, a select or a wait for that is"
                        + " not one query of css: the browser evaluates it."),
                new DiagnosticCode(SECRET, "A URL of a journey, the option of a select or the text of a wait for"
                        + " that reads a secret, a setting or a call, directly, through a parameter or through the"
                        + " source's URL: only a type takes a secret, and only from secret."),
                new DiagnosticCode(NO_SESSIONS, "A journey whose fetcher offers no browser sessions."),
                new DiagnosticCode(URL_CODE, "A journey without a URL that no login of the authorization code"
                        + " grant goes through, or one with a URL that such a login goes through: its session opens"
                        + " at the issuer's authorization endpoint."),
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
