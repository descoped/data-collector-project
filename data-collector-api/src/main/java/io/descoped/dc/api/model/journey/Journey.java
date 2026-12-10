package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * A function that walks a path through a web site in a browser session, a word of the feature {@code journey}: it
 * opens the session at its URL through its fetcher, one that offers sessions, runs its steps in the browser one at a
 * time ({@link JourneyStep}), then runs its steps on the page the browser ends on, as a request runs its steps on its
 * response. A value that starts with {@code /} is the source's URL followed by it. A journey takes no parameters and is
 * the start of its specification. A journey that a login of the authorization code grant goes through
 * ({@code OAuthLogin.journey()}) has no URL: its session opens at the issuer's authorization endpoint, and its last step
 * in the browser waits for the issuer's redirect ({@link WaitFor.Redirect}).
 *
 * @param id           the function's id
 * @param url          the URL the session opens first, or {@code null} for a journey a login of the authorization
 *                     code grant goes through, whose session opens at the issuer's authorization endpoint
 * @param fetch        the fetcher whose session the journey runs in
 * @param browserSteps the steps that run in the browser, in order
 * @param steps        the steps that run on the page after them, in order
 */
public record Journey(String id, Value url, Fetch fetch, List<JourneyStep> browserSteps, List<Step> steps)
        implements Function {

    /**
     * Creates the journey, with unmodifiable copies of its steps, in the order given.
     *
     * @param id           the function's id
     * @param url          the URL the session opens first, or {@code null}
     * @param fetch        the fetcher of the session
     * @param browserSteps the steps in the browser
     * @param steps        the steps on the page
     * @throws NullPointerException     if a part other than the URL is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the id is blank
     */
    public Journey {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(fetch, "fetch");
        browserSteps = ModelCollections.list(browserSteps, "browserSteps");
        steps = ModelCollections.list(steps, "steps");
    }

    /**
     * None: a journey takes no parameters.
     *
     * @return an empty list
     */
    @Override
    public List<String> parameters() {
        return List.of();
    }

    /**
     * {@code Journey}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Journey";
    }

    /**
     * The id, the fetcher and the kinds of its steps, without a URL, a selector or a value: each may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[id=" + id + ", fetch=" + fetch.fetcher() + ", browserSteps="
                + browserSteps.stream().map(JourneyStep::kind).toList() + ", steps=" + steps.size() + "]";
    }
}
