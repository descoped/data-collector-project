package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Click;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.GoTo;
import io.descoped.dc.api.model.Journey;
import io.descoped.dc.api.model.JourneyStep;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.OAuthGrant;
import io.descoped.dc.api.model.OAuthLogin;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.SelectOption;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.TypeSecret;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.WaitFor;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.List;

/**
 * The checks of a journey ({@link JourneyCodes}), beside the checks on the model: a journey is the start of its
 * specification, the selector of each step in the browser is one query of css, and no value of a journey but the
 * secret of a {@code type} reads a secret, a setting or a call. A journey that a login of the authorization code grant
 * goes through has no URL, ends its steps in the browser with one {@code wait for redirect}, and has no page, so its
 * steps on the page are calls without arguments; no other journey has either. Whether its fetcher offers sessions is
 * checked with the fetchers, in the texts.
 */
final class JourneyChecks {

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
    static List<Diagnostic> check(Specification model) {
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
        String of = " of the journey " + journey.id();
        if (!journey.id().equals(model.start())) {
            error(JourneyCodes.NOT_START, at, null, "The journey " + journey.id() + " is not the start of its"
                    + " specification: a run opens one browser, at its start, so a journey is its first function");
        }
        boolean code = model.logins().stream().anyMatch(login -> login instanceof OAuthLogin oauth
                && oauth.grant() == OAuthGrant.AUTHORIZATION_CODE && journey.id().equals(oauth.journey()));
        if (journey.url() == null && !code) {
            error(JourneyCodes.URL, at, null, "The journey " + journey.id() + " has no URL, and no login of the"
                    + " authorization code grant goes through it: only such a journey opens at the issuer's"
                    + " authorization endpoint");
        }
        if (journey.url() != null && code) {
            error(JourneyCodes.URL, at, "url", "The journey " + journey.id() + " has a URL, and a login of the"
                    + " authorization code grant goes through it: its session opens at the issuer's authorization"
                    + " endpoint, so it has none");
        }
        if (journey.url() != null) {
            secret(journey.url(), at, "url", "the URL" + of);
        }
        browserSteps(journey, at, of, code);
        if (code) {
            pageSteps(journey, at, of);
        }
    }

    private void browserSteps(Journey journey, StepAddress at, String of, boolean code) {
        int last = journey.browserSteps().size() - 1;
        for (int i = 0; i <= last; i++) {
            JourneyStep step = journey.browserSteps().get(i);
            StepAddress place = at.part("browserSteps").index(i);
            step(step, place, "the step " + (i + 1) + of);
            if (step instanceof WaitFor(WaitFor.Redirect(), _) && (!code || i != last)) {
                error(JourneyCodes.REDIRECT, place, UNTIL, "The step " + (i + 1) + of + " waits for the issuer's"
                        + " redirect, and " + (code ? "is not the last step in the browser: the journey ends when the"
                        + " redirect is caught" : "no login of the authorization code grant goes through the journey"));
            }
        }
        if (code && (last < 0 || !(journey.browserSteps().get(last) instanceof WaitFor(WaitFor.Redirect(), _)))) {
            error(JourneyCodes.REDIRECT, at, "browserSteps", "The journey " + journey.id() + " does not end its"
                    + " steps in the browser with wait for redirect: a login of the authorization code grant goes"
                    + " through it, and the person's login ends at the issuer's redirect");
        }
    }

    // a journey of the authorization code grant ends at the issuer's redirect, so its steps on the page read nothing
    private void pageSteps(Journey journey, StepAddress at, String of) {
        for (int i = 0; i < journey.steps().size(); i++) {
            if (!(journey.steps().get(i) instanceof Call(_, var arguments) && arguments.isEmpty())) {
                error(JourneyCodes.NO_PAGE, at.step("steps", i), null, "The step " + (i + 1) + " on the page" + of
                        + " is not a call without arguments: the journey ends at the issuer's redirect, which dc"
                        + " catches, and has no page to read");
            }
        }
    }

    private void step(JourneyStep step, StepAddress at, String what) {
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
        if (CrawlChecks.readsHidden(model, value)) {
            error(JourneyCodes.SECRET, at, field, "The value of " + what + " reads a secret, a setting or a call,"
                    + " directly, through a parameter or through the source's URL: a journey types a secret with"
                    + " type only, and its other values go where the browser takes them");
        }
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }
}
