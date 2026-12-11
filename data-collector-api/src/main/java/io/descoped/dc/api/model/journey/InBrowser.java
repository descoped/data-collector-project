package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * The walk of a {@link Journey} in a browser session: it opens the session at its URL through its fetcher, one that
 * offers sessions, and runs its steps in the browser one at a time ({@link BrowserStep}); the steps of the journey then
 * run on the page the browser ends on. A value that starts with {@code /} is the source's URL followed by it. A journey
 * that a login of the authorization code grant goes through ({@code OAuthLogin.journey()}) has no URL: its session
 * opens at the issuer's authorization endpoint, and its last step in the browser waits for the issuer's redirect
 * ({@link WaitFor.Redirect}).
 *
 * @param url   the URL the session opens first, or {@code null} for a journey a login of the authorization code grant
 *              goes through, whose session opens at the issuer's authorization endpoint
 * @param fetch the fetcher whose session the journey runs in
 * @param steps the steps that run in the browser, in order
 */
public record InBrowser(Value url, Fetch fetch, List<BrowserStep> steps) implements Journey.Walk {

    /**
     * Creates the walk, with an unmodifiable copy of its steps, in the order given.
     *
     * @param url   the URL the session opens first, or {@code null}
     * @param fetch the fetcher of the session
     * @param steps the steps in the browser
     * @throws NullPointerException if the fetcher is {@code null}, or the list or a step is
     */
    public InBrowser {
        Objects.requireNonNull(fetch, "fetch");
        steps = ModelCollections.list(steps, "steps");
    }

    /**
     * {@code InBrowser}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "InBrowser";
    }

    /**
     * The fetcher and the kinds of its steps, without a URL, a selector or a value: each may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[fetch=" + fetch.fetcher() + ", steps=" + steps.stream().map(BrowserStep::kind).toList()
                + "]";
    }
}
