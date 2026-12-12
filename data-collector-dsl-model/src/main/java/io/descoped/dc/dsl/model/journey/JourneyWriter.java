package io.descoped.dc.dsl.model.journey;

import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.BrowserStep;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.journey.WaitKind;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.model.api.ApiWriter;
import io.descoped.dc.dsl.model.api.QueryWriter;
import io.descoped.dc.dsl.model.api.RequestLineWriter;
import io.descoped.dc.dsl.model.api.RequestWriter;
import io.descoped.dc.dsl.model.api.StepWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.SecretValue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A journey, the mirror of {@link JourneyReader}: in a browser, its URL, its <code>fetch with</code> line and its steps
 * in the browser in order; by requests, its requests in order, each with its lines ({@link RequestLineWriter}), its
 * <code>next</code> lines and its <code>wait for</code>, in that order, then its <code>restart</code> line
 * ({@link RequestWriter}); then its steps on the page or the answer. A
 * journey uses the feature {@code journey}, and in a browser its fetcher's. The names of the <code>next</code> lines of
 * one journey are its own, as the reader takes them.
 */
public final class JourneyWriter {

    private static final String TARGET = "target";
    private static final String NAME = "name";

    private JourneyWriter() {
    }

    public static io.descoped.dc.dsl.journey.Journey journey(Printing printing, Journey journey) {
        StepAddress at = StepAddress.of(journey.id());
        String named = Printing.named(JourneyFeature.JOURNEY, journey.id());
        printing.uses(JourneyFeature.NAME, () -> at, null);
        Name name = printing.name(journey.id(), at, "id", "the function");
        io.descoped.dc.dsl.syntax.Value url = null;
        List<JourneyLine> lines = new ArrayList<>();
        switch (journey.walk()) {
            case InBrowser browser -> {
                url = browser.url() == null ? null : ValueWriter.value(printing, browser.url(), at, "url",
                        "the URL of " + named);
                lines.add(ValueWriter.fetch(printing, browser.fetch(), at, named));
                for (int i = 0; i < browser.steps().size(); i++) {
                    lines.add(step(printing, browser.steps().get(i), at.part("browserSteps").index(i),
                            "a step of " + named));
                }
            }
            case ByRequests requests -> {
                Set<String> nextNames = new HashSet<>();
                for (int i = 0; i < requests.requests().size(); i++) {
                    lines.add(request(printing, requests.requests().get(i), at.part("requests").index(i), i, named,
                            nextNames));
                }
                if (requests.restart() != null) {
                    lines.add(RequestWriter.restart(requests.restart(), printing.trivia(at.part("restart"))));
                }
            }
        }
        return new io.descoped.dc.dsl.journey.Journey(Printing.NO_SPAN, printing.trivia(at), name, url, lines,
                new StepWriter(printing).steps(journey.steps(), at, 0), Leading.NONE);
    }

    // block: the journey, for a message
    private static io.descoped.dc.dsl.journey.JourneyRequest request(Printing printing, JourneyRequest request,
                                                                     StepAddress at, int index, String block,
                                                                     Set<String> nextNames) {
        String what = "the request " + (index + 1) + " of " + block;
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, request.url(), at, "url", "the URL of "
                + what);
        if (request.url() instanceof FunctionCall) {
            // in a journey, a method word that a name follows starts a function, not a request
            printing.report(PrintCodes.NOT_WRITABLE, at, "url", "the URL of " + what + " is a call, which the text"
                    + " writes as a string there: \"${...}\"");
        }
        RequestLineWriter lines = new RequestLineWriter(printing, at, what);
        List<io.descoped.dc.dsl.syntax.JourneyStep> steps = new ArrayList<>(request.next().size() + 1);
        for (int i = 0; i < request.next().size(); i++) {
            Next next = request.next().get(i);
            StepAddress field = at.part("next").index(i);
            Name name = printing.name(next.name(), field, NAME, "the next value");
            if (!nextNames.add(next.name())) {
                printing.report(PrintCodes.DUPLICATE_NEXT, field, NAME, Printing.named("next value", next.name())
                        + " is given twice in " + block + "; the text reads the next values of a journey by name");
            }
            steps.add(new io.descoped.dc.dsl.api.Next(Printing.NO_SPAN, Printing.NO_TRIVIA, name,
                    QueryWriter.query(printing, next.query(), field.part("query")),
                    ValueWriter.offset(printing, next.add(), field)));
        }
        AnswerWait until = request.until();
        if (until != null) {
            StepAddress field = at.part("until");
            steps.add(new io.descoped.dc.dsl.journey.AnswerWait(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    QueryWriter.query(printing, until.left(), field.part("left")),
                    ApiWriter.comparison(until.comparison()),
                    QueryWriter.query(printing, until.right(), field.part("right")),
                    RequestLineWriter.duration(printing, until.every(), field, "every", "the wait of " + what),
                    RequestLineWriter.duration(printing, until.upTo(), field, "upTo", "the longest wait of " + what)));
        }
        return new io.descoped.dc.dsl.journey.JourneyRequest(Printing.NO_SPAN, Printing.NO_TRIVIA,
                ApiWriter.method(request.method()), url, lines.lines(request.login(), request.signer(), null,
                request.headers(), request.body(), request.retry(), request.accept()), steps, Leading.NONE);
    }

    private static JourneyLine step(Printing printing, BrowserStep step, StepAddress at, String what) {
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
