package io.descoped.dc.core.journey;

import java.util.List;

/**
 * The codes of the checks of a journey ({@code JourneyChecks}, and the check of its fetcher in the texts): what a
 * journey cannot be, found before it runs. Each names the kind of finding; the diagnostic's address and field say
 * where it is.
 */
public final class JourneyCodes {

    /**
     * A journey that is not the start of its specification, its first function: a run opens one browser, at its
     * start, and what a journey by requests does is where a run starts from, so a specification has one journey at
     * most, and it is where the run starts.
     */
    public static final String NOT_START = "journey.not-start";

    /**
     * A selector of a step in the browser ({@code type}, {@code click}, {@code select}, {@code wait for}) that is not
     * one query of {@code css}, without an input and without bindings: the browser evaluates it against the page.
     */
    public static final String SELECTOR_NOT_CSS = "journey.selector-not-css";

    /**
     * A URL of a journey in a browser, the option of a {@code select} or the text of a {@code wait for} that reads a
     * secret, a setting or a call: directly, through a parameter, or, when it starts with {@code /}, through the
     * source's URL. Only a {@code type} types a secret. And a {@code next} of a journey by requests that reads a name
     * that reads one: the values of a journey are kept with what it has done.
     */
    public static final String SECRET = "journey.secret";

    /**
     * The fetcher of a journey's {@code fetch with} offers no browser sessions.
     */
    public static final String NO_SESSIONS = "journey.no-sessions";

    /**
     * A journey without a URL that no login of the authorization code grant goes through, or one with a URL that such
     * a login goes through: the session of such a journey opens at the issuer's authorization endpoint, and no other
     * journey can open without a URL.
     */
    public static final String URL = "journey.url";

    /**
     * A {@code wait for redirect} that is not the last step in the browser of a journey a login of the authorization
     * code grant goes through, or such a journey whose last step in the browser is not one: the journey ends when the
     * issuer's redirect is caught.
     */
    public static final String REDIRECT = "journey.redirect";

    /**
     * A step on the page other than a call without arguments in a journey a login of the authorization code grant goes
     * through: it ends at the issuer's redirect, which dc catches, and has no page to read.
     */
    public static final String NO_PAGE = "journey.no-page";

    /**
     * A {@code wait for} on a request of a journey by requests that is not a {@code get}: the wait sends the request
     * again, and a {@code post}, a {@code put} or a {@code delete} sent again does again what it does, such as make a
     * job, as {@code retry while} is held to a {@code get}.
     */
    public static final String WAIT_METHOD = "journey.wait-method";

    /**
     * A {@code wait for} whose wait between two sendings ({@code every}) is longer than its longest wait
     * ({@code up to}): the request would be sent once and never again.
     */
    public static final String WAIT_EVERY = "journey.wait-every";

    /**
     * Every code of the checks of a journey, in the order above.
     */
    public static final List<String> ALL = List.of(NOT_START, SELECTOR_NOT_CSS, SECRET, NO_SESSIONS, URL, REDIRECT,
            NO_PAGE, WAIT_METHOD, WAIT_EVERY);

    private JourneyCodes() {
    }
}
