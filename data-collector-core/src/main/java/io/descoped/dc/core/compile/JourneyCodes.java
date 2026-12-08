package io.descoped.dc.core.compile;

import java.util.List;

/**
 * The codes of the checks of a journey ({@code JourneyChecks}, and the check of its fetcher in the texts): what a
 * journey cannot be, found before it runs. Each names the kind of finding; the diagnostic's address and field say
 * where it is.
 */
public final class JourneyCodes {

    /**
     * A journey that is not the start of its specification, its first function: a run opens one browser, at its
     * start, so a specification has one journey at most, and it is where the run starts.
     */
    public static final String NOT_START = "journey.not-start";

    /**
     * A selector of a step in the browser ({@code type}, {@code click}, {@code select}, {@code wait for}) that is not
     * one query of {@code css}, without an input and without bindings: the browser evaluates it against the page.
     */
    public static final String SELECTOR_NOT_CSS = "journey.selector-not-css";

    /**
     * A URL of a journey, the option of a {@code select} or the text of a {@code wait for} that reads a secret, a
     * setting or a call: directly, through a parameter, or, when it starts with {@code /}, through the source's URL.
     * Only a {@code type} types a secret.
     */
    public static final String SECRET = "journey.secret";

    /**
     * The fetcher of a journey's {@code fetch with} offers no browser sessions.
     */
    public static final String NO_SESSIONS = "journey.no-sessions";

    /**
     * Every code of the checks of a journey, in the order above.
     */
    public static final List<String> ALL = List.of(NOT_START, SELECTOR_NOT_CSS, SECRET, NO_SESSIONS);

    private JourneyCodes() {
    }
}
