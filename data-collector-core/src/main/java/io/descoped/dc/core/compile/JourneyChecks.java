package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Click;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.GoTo;
import io.descoped.dc.api.model.Journey;
import io.descoped.dc.api.model.JourneyStep;
import io.descoped.dc.api.model.LanguageQuery;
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
 * secret of a {@code type} reads a secret, a setting or a call. Whether its fetcher offers sessions is checked with
 * the fetchers, in the texts.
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
        secret(journey.url(), at, "url", "the URL" + of);
        for (int i = 0; i < journey.browserSteps().size(); i++) {
            step(journey.browserSteps().get(i), at.part("browserSteps").index(i), "the step " + (i + 1) + of);
        }
    }

    private void step(JourneyStep step, StepAddress at, String what) {
        switch (step) {
            case GoTo(var url) -> secret(url, at, "url", "the URL of " + what);
            case TypeSecret(var target, var _) -> selector(target, at, TARGET, what);
            case Click(var target) -> selector(target, at, TARGET, what);
            case SelectOption(var target, var option) -> {
                selector(target, at, TARGET, what);
                secret(option, at, "option", "the option of " + what);
            }
            case WaitFor(WaitFor.Url(var url), var _) -> secret(url, at, UNTIL, "the URL of " + what);
            case WaitFor(WaitFor.Text(var text), var _) -> secret(text, at, UNTIL, "the text of " + what);
            case WaitFor(WaitFor.Element(var selector), var _) -> selector(selector, at, UNTIL, what);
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
