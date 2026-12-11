package io.descoped.dc.core.journey;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.BrowserStep;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.compile.HiddenValues;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The checks of a journey ({@link JourneyCodes}), beside the checks on the model: a journey is the start of its
 * specification, of either kind. In a browser: the selector of each step in the browser is one query of css, and no
 * value of a journey but the secret of a {@code type} reads a secret, a setting or a call. A journey that a login of
 * the authorization code grant goes through has no URL, ends its steps in the browser with one
 * {@code wait for redirect}, and has no page, so its steps on the page are calls without arguments; no other journey
 * has either. Whether its fetcher offers sessions is checked with the fetchers, in the texts. By requests: the rules of
 * a browser do not hold, since there is none; a {@code next} reads the answer, never a name that reads a secret, a
 * setting or a call, since the values of a journey are kept; a {@code wait for} is on a {@code get} only, and waits
 * between two sendings no longer than its longest wait. Its requests are checked as any request is.
 */
public final class JourneyChecks {

    private static final String THE_JOURNEY = "The journey ";
    private static final String CSS = "css";
    private static final String TARGET = "target";
    private static final String UNTIL = "until";

    private final Specification model;
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    private JourneyChecks(Specification model) {
        this.model = model;
    }

    /**
     * Checks the journeys of a model.
     *
     * @param model the model
     * @return the errors, journey by journey in the order of its lines; empty when the model has no journey
     */
    public static List<Diagnostic> check(Specification model) {
        JourneyChecks checks = new JourneyChecks(model);
        for (Function function : model.functions().values()) {
            if (function instanceof Journey journey) {
                checks.journey(journey);
            }
        }
        return List.copyOf(checks.diagnostics);
    }

    private void journey(Journey journey) {
        StepAddress at = StepAddress.of(journey.id());
        if (!journey.id().equals(model.start())) {
            error(JourneyCodes.NOT_START, at, null, THE_JOURNEY + journey.id() + " is not the start of its"
                    + " specification: " + (journey.inBrowser() != null ? "a run opens one browser, at its start"
                    : "what a journey by requests does is where a run starts from") + ", so a journey is its first"
                    + " function");
        }
        switch (journey.walk()) {
            case InBrowser browser -> browser(journey, browser, at);
            case ByRequests requests -> requests(journey, requests, at);
        }
    }

    // a journey by requests: each next reads the answer, and no name that reads a secret, a setting or a call, since
    // the values of a journey are kept; a wait is on a get only, and sends the request again within its bound
    private void requests(Journey journey, ByRequests walk, StepAddress at) {
        for (int i = 0; i < walk.requests().size(); i++) {
            JourneyRequest request = walk.requests().get(i);
            AnswerWait wait = request.until();
            StepAddress until = at.part("requests").index(i).part(UNTIL);
            String of = " of the request " + (i + 1) + " of the journey " + journey.id();
            if (wait != null && request.method() != Method.GET) {
                error(JourneyCodes.WAIT_METHOD, until, null, "The wait for" + of + " sends a "
                        + request.method().name().toLowerCase(Locale.ROOT) + " again: a request sent again does"
                        + " again what it does, such as make a job, so only a get waits; make the job with its own"
                        + " request and wait on a get of it");
            }
            if (wait != null && wait.every().compareTo(wait.upTo()) > 0) {
                error(JourneyCodes.WAIT_EVERY, until, "every", "The wait for" + of + " waits " + wait.every()
                        + " between two sendings, longer than its longest wait " + wait.upTo() + ": the request would"
                        + " be sent once");
            }
            for (int j = 0; j < request.next().size(); j++) {
                Next next = request.next().get(j);
                if (readsHidden(next.query())) {
                    error(JourneyCodes.SECRET, at.part("requests").index(i).part("next").index(j), "query",
                            "The next " + next.name() + " of the request " + (i + 1) + " of the journey "
                                    + journey.id() + " reads a name that reads a secret, a setting or a call: the"
                                    + " values of a journey are kept with what it has done, so they read its answers"
                                    + " only");
                }
            }
        }
    }

    // whether a query reads a name, by itself, through a binding or through its input, that reads a secret, a setting
    // or a call: a parameter of the specification whose value does
    private boolean readsHidden(Query query) {
        Query current = query;
        while (current != null) {
            Query input = null;
            switch (current) {
                case LanguageQuery language -> {
                    for (String name : language.bindings().values()) {
                        if (hiddenName(name)) {
                            return true;
                        }
                    }
                    input = language.input();
                }
                case Reference(var name) -> {
                    if (hiddenName(name)) {
                        return true;
                    }
                }
                default -> {
                    // the response body, an item stream and a literal read no name
                }
            }
            current = input;
        }
        return false;
    }

    private boolean hiddenName(String name) {
        Value parameter = model.parameters().get(name);
        return parameter != null && HiddenValues.readsHidden(model, parameter);
    }

    private void browser(Journey journey, InBrowser browser, StepAddress at) {
        String of = " of the journey " + journey.id();
        boolean code = model.logins().stream().anyMatch(login -> login instanceof OAuthLogin oauth
                && oauth.grant() == OAuthGrant.AUTHORIZATION_CODE && journey.id().equals(oauth.journey()));
        if (browser.url() == null && !code) {
            error(JourneyCodes.URL, at, null, THE_JOURNEY + journey.id() + " has no URL, and no login of the"
                    + " authorization code grant goes through it: only such a journey opens at the issuer's"
                    + " authorization endpoint");
        }
        if (browser.url() != null && code) {
            error(JourneyCodes.URL, at, "url", THE_JOURNEY + journey.id() + " has a URL, and a login of the"
                    + " authorization code grant goes through it: its session opens at the issuer's authorization"
                    + " endpoint, so it has none");
        }
        if (browser.url() != null) {
            secret(browser.url(), at, "url", "the URL" + of);
        }
        int last = browser.steps().size() - 1;
        for (int i = 0; i <= last; i++) {
            BrowserStep step = browser.steps().get(i);
            StepAddress place = at.part("browserSteps").index(i);
            step(step, place, "the step " + (i + 1) + of);
            if (step instanceof WaitFor(WaitFor.Redirect(), _) && (!code || i != last)) {
                error(JourneyCodes.REDIRECT, place, UNTIL, "The step " + (i + 1) + of + " waits for the issuer's"
                        + " redirect, and " + (code ? "is not the last step in the browser: the journey ends when the"
                        + " redirect is caught" : "no login of the authorization code grant goes through the journey"));
            }
        }
        if (code && (last < 0 || !(browser.steps().get(last) instanceof WaitFor(WaitFor.Redirect(), _)))) {
            error(JourneyCodes.REDIRECT, at, "browserSteps", THE_JOURNEY + journey.id() + " does not end its"
                    + " steps in the browser with wait for redirect: a login of the authorization code grant goes"
                    + " through it, and the person's login ends at the issuer's redirect");
        }
        if (code) {
            for (int i = 0; i < journey.steps().size(); i++) {
                if (!(journey.steps().get(i) instanceof Call(_, var arguments) && arguments.isEmpty())) {
                    error(JourneyCodes.NO_PAGE, at.step("steps", i), null, "The step " + (i + 1) + " on the page" + of
                            + " is not a call without arguments: the journey ends at the issuer's redirect, which dc"
                            + " catches, and has no page to read");
                }
            }
        }
    }

    private void step(BrowserStep step, StepAddress at, String what) {
        switch (step) {
            case GoTo(var url) -> secret(url, at, "url", "the URL of " + what);
            case TypeSecret(var target, _) -> selector(target, at, TARGET, what);
            case Click(var target) -> selector(target, at, TARGET, what);
            case SelectOption(var target, var option) -> {
                selector(target, at, TARGET, what);
                secret(option, at, "option", "the option of " + what);
            }
            case WaitFor(WaitFor.Url(var url), _) -> secret(url, at, UNTIL, "the URL of " + what);
            case WaitFor(WaitFor.Text(var text), _) -> secret(text, at, UNTIL, "the text of " + what);
            case WaitFor(WaitFor.Element(var selector), _) -> selector(selector, at, UNTIL, what);
            case WaitFor(WaitFor.Redirect(), _) -> {
                // the issuer's redirect has no value
            }
        }
    }

    // a selector is one query of css alone: the browser evaluates it against the page as it stands
    private void selector(Query query, StepAddress at, String field, String what) {
        if (!(query instanceof LanguageQuery(var language, _, var input, var bindings) && CSS.equals(language)
                && input == null && bindings.isEmpty())) {
            error(JourneyCodes.SELECTOR_NOT_CSS, at, field, "The selector of " + what + " is not one query of css:"
                    + " the browser finds an element of the page by a css query alone");
        }
    }

    // a journey's URLs, options and texts go where the browser takes them: none reads a secret, a setting or a call
    private void secret(Value value, StepAddress at, String field, String what) {
        if (HiddenValues.readsHidden(model, value)) {
            error(JourneyCodes.SECRET, at, field, "The value of " + what + " reads a secret, a setting or a call,"
                    + " directly, through a parameter or through the source's URL: a journey types a secret with"
                    + " type only, and its other values go where the browser takes them");
        }
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }
}
