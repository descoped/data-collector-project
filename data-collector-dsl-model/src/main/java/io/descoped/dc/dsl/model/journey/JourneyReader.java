package io.descoped.dc.dsl.model.journey;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Restart;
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
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.model.api.ApiReader;
import io.descoped.dc.dsl.model.api.FetchReader;
import io.descoped.dc.dsl.model.api.QueryReader;
import io.descoped.dc.dsl.model.api.RequestLineReader;
import io.descoped.dc.dsl.model.api.RequestReader;
import io.descoped.dc.dsl.model.api.StepReader;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.JourneyLine;
import io.descoped.dc.dsl.syntax.JourneyStep;
import io.descoped.dc.dsl.syntax.Span;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A journey: in a browser, its URL, when it has one, the fetcher of its session and its steps in the browser; by
 * requests, its requests, each read as the lines of a request are ({@link RequestLineReader}), an <code>auth</code>
 * line among them, with its <code>next</code> lines, whose names are the journey's own and unique in it, and at most
 * one <code>wait for</code>; then its steps on the page or the answer. Its places, under the journey's
 * {@code StepAddress.of(id)}: {@code .part("url")}; the <code>fetch with</code> line {@code .part("fetch")}, with its
 * options under it as a request's are; each step in the browser {@code .part("browserSteps").index(i)}, with its URL
 * {@code .part("url")}, its selector {@code .part("target")}, the secret of a <code>type</code> {@code .part("secret")},
 * the option of a <code>select</code> {@code .part("option")}, what a <code>wait for</code> waits for
 * {@code .part("until")} and its longest wait {@code .part("upTo")} under it; each request
 * {@code .part("requests").index(i)}, its lines as a request's, each <code>next</code> {@code .part("next").index(j)}
 * and its <code>wait for</code> {@code .part("until")} under it; the <code>restart</code> line
 * {@code .part("restart")}, as a feed's is read ({@link RequestReader}); and its steps on the page or the answer under
 * the journey, as a request's are. A longest wait of zero, below or too long is reported
 * ({@link ModelCodes#OUT_OF_RANGE}). A journey with requests and a URL, a <code>fetch with</code> or a step in the
 * browser, and one in a browser with a <code>restart</code> line, is reported ({@link ModelCodes#JOURNEY_MIXED}), and
 * one with neither a
 * <code>fetch with</code> nor a request ({@link SyntaxCodes#MISSING}).
 */
public final class JourneyReader {

    private static final String TARGET = "target";

    private JourneyReader() {
    }

    /**
     * The journey, whose own place and name the function reader has put at its address.
     */
    public static Journey journey(Reading reading, io.descoped.dc.dsl.journey.Journey journey, StepAddress at) {
        String id = journey.name().text();
        // a journey a login of the authorization code grant goes through has no URL, nor has a journey by requests
        Value url = null;
        if (journey.url() != null) {
            reading.put(at.part("url"), journey.url().span());
            url = ValueReader.value(reading, journey.url());
        }
        Fetch fetch = null;
        Span browser = journey.url() == null ? null : journey.url().span();
        List<BrowserStep> browserSteps = new ArrayList<>();
        List<JourneyRequest> requests = new ArrayList<>();
        Span firstRequest = null;
        Span restartLine = null;
        Restart restart = null;
        Map<String, Span> seen = new HashMap<>();
        Map<String, Span> nextNames = new HashMap<>();
        for (JourneyLine line : journey.lines()) {
            switch (line) {
                case FetchWith written -> {
                    browser = browser == null ? written.span() : browser;
                    if (reading.once(seen, "fetch", written.span())) {
                        fetch = FetchReader.read(reading, written, at.part("fetch"));
                    }
                }
                case io.descoped.dc.dsl.journey.JourneyRequest request -> {
                    firstRequest = firstRequest == null ? request.span() : firstRequest;
                    requests.add(request(reading, request, at.part("requests").index(requests.size()), nextNames));
                }
                case io.descoped.dc.dsl.api.Restart written -> {
                    restartLine = restartLine == null ? written.span() : restartLine;
                    if (reading.once(seen, "restart", written.span())) {
                        restart = new RequestReader(reading).restart(written, at.part("restart"));
                    }
                }
                default -> {
                    browser = browser == null ? line.span() : browser;
                    StepAddress place = at.part("browserSteps").index(browserSteps.size());
                    reading.put(place, line.span());
                    browserSteps.add(step(reading, line, place));
                }
            }
        }
        List<io.descoped.dc.api.model.api.Step> steps = new StepReader(reading).steps(journey.steps(), at);
        if (!requests.isEmpty()) {
            if (browser != null) {
                reading.report(ModelCodes.JOURNEY_MIXED, firstRequest, "the journey '" + Reading.shown(id) + "' has"
                        + " requests, and a URL, a fetch with or a step in the browser: a journey walks in a browser"
                        + " or by requests, never both");
            }
            return new Journey(id, new ByRequests(requests, restart), steps);
        }
        if (restartLine != null) {
            reading.report(ModelCodes.JOURNEY_MIXED, restartLine, "the journey '" + Reading.shown(id) + "' has a"
                    + " restart line, which a journey by requests has: a journey in a browser restarts from the "
                    + "beginning in each run");
        }
        if (fetch == null) {
            reading.report(SyntaxCodes.MISSING, journey.name().span(), "the journey '" + Reading.shown(id) + "' has"
                    + " neither a fetch with nor a request: a journey in a browser has the fetcher of its session,"
                    + " and a journey by requests its requests");
            // a stand-in, so that the reading goes on: the model is not given with a diagnostic
            fetch = new Fetch("browser", Map.of());
        }
        return new Journey(id, new InBrowser(url, fetch, browserSteps), steps);
    }

    // a request of a journey: its lines, its values and its wait
    private static JourneyRequest request(Reading reading, io.descoped.dc.dsl.journey.JourneyRequest request,
                                          StepAddress at, Map<String, Span> nextNames) {
        reading.put(at, request.span());
        reading.put(at.part("url"), request.url().span());
        Value url = ValueReader.value(reading, request.url());
        RequestLineReader lines = new RequestLineReader(reading, at);
        lines.read(request.lines());
        List<Next> next = new ArrayList<>();
        Map<String, Span> seen = new HashMap<>();
        AnswerWait until = null;
        for (JourneyStep step : request.steps()) {
            switch (step) {
                case io.descoped.dc.dsl.api.Next line -> {
                    StepAddress field = at.part("next").index(next.size());
                    reading.put(field, line.span());
                    reading.put(field.part("name"), line.name().span());
                    reading.unique(nextNames, line.name(), ModelCodes.DUPLICATE_NEXT, "the next value");
                    next.add(new Next(line.name().text(), QueryReader.query(reading, line.query(),
                            field.part("query")), ApiReader.add(reading, line, field)));
                }
                case io.descoped.dc.dsl.journey.AnswerWait line -> {
                    if (reading.once(seen, "wait", line.span())) {
                        until = answerWait(reading, line, at.part("until"));
                    }
                }
            }
        }
        return new JourneyRequest(ApiReader.method(request.method()), url, lines.login(), lines.headers(),
                lines.signer(), lines.body(), lines.retry(), lines.accept(), next, until);
    }

    // wait for left comparison right every d up to d
    private static AnswerWait answerWait(Reading reading, io.descoped.dc.dsl.journey.AnswerWait wait, StepAddress at) {
        reading.put(at, wait.span());
        Query left = QueryReader.query(reading, wait.left(), at.part("left"));
        Query right = QueryReader.query(reading, wait.right(), at.part("right"));
        reading.put(at.part("every"), wait.every().span());
        Duration every = RequestLineReader.duration(reading, wait.every(), "a wait for");
        reading.put(at.part("upTo"), wait.upTo().span());
        Duration upTo = RequestLineReader.duration(reading, wait.upTo(), "a wait for");
        return new AnswerWait(left, ApiReader.comparison(wait.comparison()), right, every, upTo);
    }

    private static BrowserStep step(Reading reading, JourneyLine line, StepAddress at) {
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
            case io.descoped.dc.dsl.api.Restart _ -> throw new IllegalStateException("a restart line is not a step"
                    + " in the browser");
            case io.descoped.dc.dsl.journey.JourneyRequest _ -> throw new IllegalStateException("a request is not a"
                    + " step in the browser");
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
