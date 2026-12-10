package io.descoped.dc.dsl.model.journey;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyStep;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.api.FetchReader;
import io.descoped.dc.dsl.model.api.QueryReader;
import io.descoped.dc.dsl.model.api.RequestLineReader;
import io.descoped.dc.dsl.model.api.StepReader;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Span;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A journey: its URL, when it has one, the fetcher of its session, its steps in the browser and its steps on the page. Its places, under
 * the journey's {@code StepAddress.of(id)}: {@code .part("url")}; the <code>fetch with</code> line {@code .part("fetch")},
 * with its options under it as a request's are; each step in the browser {@code .part("browserSteps").index(i)}, with
 * its URL {@code .part("url")}, its selector {@code .part("target")}, the secret of a <code>type</code>
 * {@code .part("secret")}, the option of a <code>select</code> {@code .part("option")}, what a <code>wait for</code>
 * waits for {@code .part("until")} and its longest wait {@code .part("upTo")} under it; and its steps on the page under
 * the journey, as a request's are. A longest wait of zero, below or too long is reported
 * ({@link ModelCodes#OUT_OF_RANGE}).
 */
public final class JourneyReader {

    private static final String TARGET = "target";

    private JourneyReader() {
    }

    /**
     * The journey, whose own place and name the function reader has put at its address.
     */
    public static Journey journey(Reading reading, io.descoped.dc.dsl.journey.Journey journey, StepAddress at) {
        // a journey a login of the authorization code grant goes through has no URL
        Value url = null;
        if (journey.url() != null) {
            reading.put(at.part("url"), journey.url().span());
            url = ValueReader.value(reading, journey.url());
        }
        Fetch fetch = null;
        List<JourneyStep> browserSteps = new ArrayList<>();
        Map<String, Span> seen = new HashMap<>();
        for (JourneyLine line : journey.lines()) {
            if (line instanceof FetchWith written) {
                if (reading.once(seen, "fetch", written.span())) {
                    fetch = FetchReader.read(reading, written, at.part("fetch"));
                }
            } else {
                StepAddress place = at.part("browserSteps").index(browserSteps.size());
                reading.put(place, line.span());
                browserSteps.add(step(reading, line, place));
            }
        }
        // the parser refuses a journey without its fetch with
        return new Journey(journey.name().text(), url, fetch, browserSteps,
                new StepReader(reading).steps(journey.steps(), at));
    }

    private static JourneyStep step(Reading reading, JourneyLine line, StepAddress at) {
        return switch (line) {
            case io.descoped.dc.dsl.journey.GoTo go -> {
                reading.put(at.part("url"), go.url().span());
                yield new GoTo(ValueReader.value(reading, go.url()));
            }
            case io.descoped.dc.dsl.journey.TypeSecret type -> {
                Query target = QueryReader.query(reading, type.target(), at.part(TARGET));
                reading.put(at.part("secret"), type.secret().span());
                yield new TypeSecret(target, (Secret) ValueReader.value(reading, type.secret()));
            }
            case io.descoped.dc.dsl.journey.Click click -> new Click(QueryReader.query(reading, click.target(),
                    at.part(TARGET)));
            case io.descoped.dc.dsl.journey.SelectOption select -> {
                Query target = QueryReader.query(reading, select.target(), at.part(TARGET));
                reading.put(at.part("option"), select.option().span());
                yield new SelectOption(target, ValueReader.value(reading, select.option()));
            }
            case io.descoped.dc.dsl.journey.WaitFor wait -> waitFor(reading, wait, at);
            case FetchWith _ -> throw new IllegalStateException("a fetch with is not a step in the browser");
        };
    }

    private static WaitFor waitFor(Reading reading, io.descoped.dc.dsl.journey.WaitFor wait, StepAddress at) {
        StepAddress until = at.part("until");
        WaitFor.Until condition = switch (wait.kind()) {
            case URL -> {
                reading.put(until, wait.value().span());
                yield new WaitFor.Url(ValueReader.value(reading, wait.value()));
            }
            case TEXT -> {
                reading.put(until, wait.value().span());
                yield new WaitFor.Text(ValueReader.value(reading, wait.value()));
            }
            case ELEMENT -> new WaitFor.Element(QueryReader.query(reading, wait.element(), until));
            case REDIRECT -> new WaitFor.Redirect();
        };
        reading.put(at.part("upTo"), wait.upTo().span());
        Duration upTo = RequestLineReader.duration(reading, wait.upTo(), "a wait for");
        return new WaitFor(condition, upTo);
    }
}
