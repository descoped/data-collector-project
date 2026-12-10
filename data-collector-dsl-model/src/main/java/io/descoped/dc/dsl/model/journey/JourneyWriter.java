package io.descoped.dc.dsl.model.journey;

import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyStep;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.journey.WaitKind;
import io.descoped.dc.dsl.model.api.QueryWriter;
import io.descoped.dc.dsl.model.api.RequestLineWriter;
import io.descoped.dc.dsl.model.api.StepWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.SecretValue;

import java.util.ArrayList;
import java.util.List;

/**
 * A journey, the mirror of {@link JourneyReader}: its URL, its <code>fetch with</code> line, its steps in the browser
 * in order, then its steps on the page. A journey uses the feature {@code journey}, and its fetcher's.
 */
public final class JourneyWriter {

    private static final String TARGET = "target";

    private JourneyWriter() {
    }

    public static io.descoped.dc.dsl.journey.Journey journey(Printing printing, Journey journey) {
        StepAddress at = StepAddress.of(journey.id());
        String named = Printing.named(JourneyFeature.JOURNEY, journey.id());
        printing.uses(JourneyFeature.NAME, () -> at, null);
        Name name = printing.name(journey.id(), at, "id", "the function");
        io.descoped.dc.dsl.syntax.Value url = journey.url() == null ? null : ValueWriter.value(printing,
                journey.url(), at, "url", "the URL of " + named);
        List<JourneyLine> lines = new ArrayList<>();
        lines.add(ValueWriter.fetch(printing, journey.fetch(), at, named));
        for (int i = 0; i < journey.browserSteps().size(); i++) {
            lines.add(step(printing, journey.browserSteps().get(i), at.part("browserSteps").index(i),
                    "a step of " + named));
        }
        return new io.descoped.dc.dsl.journey.Journey(Printing.NO_SPAN, Printing.NO_TRIVIA, name, url, lines,
                new StepWriter(printing).steps(journey.steps(), at, 0), Leading.NONE);
    }

    private static JourneyLine step(Printing printing, JourneyStep step, StepAddress at, String what) {
        return switch (step) {
            case GoTo(var url) -> new io.descoped.dc.dsl.journey.GoTo(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    ValueWriter.value(printing, url, at, "url", "the URL of " + what));
            case TypeSecret(var target, var secret) -> new io.descoped.dc.dsl.journey.TypeSecret(Printing.NO_SPAN,
                    Printing.NO_TRIVIA, QueryWriter.query(printing, target, at.part(TARGET)),
                    (SecretValue) ValueWriter.value(printing, secret, at, "secret", "the secret of " + what));
            case Click(var target) -> new io.descoped.dc.dsl.journey.Click(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    QueryWriter.query(printing, target, at.part(TARGET)));
            case SelectOption(var target, var option) -> new io.descoped.dc.dsl.journey.SelectOption(Printing.NO_SPAN,
                    Printing.NO_TRIVIA, QueryWriter.query(printing, target, at.part(TARGET)),
                    ValueWriter.value(printing, option, at, "option", "the option of " + what));
            case WaitFor(var until, var upTo) -> {
                io.descoped.dc.dsl.syntax.DurationLiteral bound = RequestLineWriter.duration(printing, upTo, at,
                        "upTo", "the longest wait of " + what);
                yield switch (until) {
                    case WaitFor.Url(var url) -> new io.descoped.dc.dsl.journey.WaitFor(Printing.NO_SPAN,
                            Printing.NO_TRIVIA, WaitKind.URL, null, ValueWriter.value(printing, url, at, "until",
                            "the URL of " + what), bound);
                    case WaitFor.Text(var text) -> new io.descoped.dc.dsl.journey.WaitFor(Printing.NO_SPAN,
                            Printing.NO_TRIVIA, WaitKind.TEXT, null, ValueWriter.value(printing, text, at, "until",
                            "the text of " + what), bound);
                    case WaitFor.Element(var selector) -> new io.descoped.dc.dsl.journey.WaitFor(Printing.NO_SPAN,
                            Printing.NO_TRIVIA, WaitKind.ELEMENT, QueryWriter.query(printing, selector,
                            at.part("until")), null, bound);
                    case WaitFor.Redirect _ -> new io.descoped.dc.dsl.journey.WaitFor(Printing.NO_SPAN,
                            Printing.NO_TRIVIA, WaitKind.REDIRECT, null, null, bound);
                };
            }
        };
    }
}
