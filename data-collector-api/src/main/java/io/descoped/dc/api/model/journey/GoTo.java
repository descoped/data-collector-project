package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Value;

import java.util.Objects;

/**
 * A step of a journey in a browser ({@link InBrowser}) that opens a URL in its browser session, and waits until
 * the page has loaded.
 *
 * @param url the URL; one that starts with {@code /} is the source's URL followed by it
 */
public record GoTo(Value url) implements BrowserStep {

    /**
     * Creates the step.
     *
     * @param url the URL
     * @throws NullPointerException if the URL is {@code null}
     */
    public GoTo {
        Objects.requireNonNull(url, "url");
    }

    /**
     * {@code GoTo}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "GoTo";
    }

    /**
     * The kind, without the URL: it may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "GoTo[]";
    }
}
