package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Value;

import java.time.Duration;
import java.util.Objects;

/**
 * A step of a journey in a browser ({@link InBrowser}) that waits until the page matches: its URL starts with a
 * URL ({@link Url}), it shows a text ({@link Text}), or it has an element a selector matches ({@link Element}); or until the session caught the
 * issuer's redirect of a login of the authorization code grant ({@link Redirect}). Past the longest wait the run
 * fails. A person may act meanwhile, such as approve a login in an app.
 *
 * @param until what it waits for
 * @param upTo  the longest wait, longer than zero
 */
public record WaitFor(Until until, Duration upTo) implements BrowserStep {

    /**
     * What a {@link WaitFor} waits for.
     */
    public sealed interface Until permits Url, Text, Element, Redirect {
    }

    /**
     * The URL of the page starts with a URL.
     *
     * @param url the start of the URL; one that starts with {@code /} is the source's URL followed by it
     */
    public record Url(Value url) implements Until {

        /**
         * Creates the condition.
         *
         * @param url the start of the URL
         * @throws NullPointerException if the URL is {@code null}
         */
        public Url {
            Objects.requireNonNull(url, "url");
        }

        /**
         * The kind, without the URL: it may read a parameter.
         *
         * @return the text for a log or a message
         */
        @Override
        public String toString() {
            return "Url[]";
        }
    }

    /**
     * The page shows a text.
     *
     * @param text the text; not secret
     */
    public record Text(Value text) implements Until {

        /**
         * Creates the condition.
         *
         * @param text the text
         * @throws NullPointerException if the text is {@code null}
         */
        public Text {
            Objects.requireNonNull(text, "text");
        }

        /**
         * The kind, without the text: it may read a parameter.
         *
         * @return the text for a log or a message
         */
        @Override
        public String toString() {
            return "Text[]";
        }
    }

    /**
     * The page has an element a selector matches.
     *
     * @param selector the selector
     */
    public record Element(Query selector) implements Until {

        /**
         * Creates the condition.
         *
         * @param selector the selector
         * @throws NullPointerException if the selector is {@code null}
         */
        public Element {
            Objects.requireNonNull(selector, "selector");
        }

        /**
         * The kind, without the selector.
         *
         * @return the text for a log or a message
         */
        @Override
        public String toString() {
            return "Element[]";
        }
    }

    /**
     * The issuer's redirect to the redirect URI of the login of the authorization code grant that goes through the
     * journey, which the session catches before it leaves the browser: the last step in the browser of such a journey,
     * while the person logs in.
     */
    public record Redirect() implements Until {
    }

    /**
     * Creates the step.
     *
     * @param until what it waits for
     * @param upTo  the longest wait
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the longest wait is not longer than zero
     */
    public WaitFor {
        Objects.requireNonNull(until, "until");
        Objects.requireNonNull(upTo, "upTo");
        if (upTo.isNegative() || upTo.isZero()) {
            throw new IllegalArgumentException("upTo is not longer than zero: " + upTo);
        }
    }

    /**
     * {@code WaitFor}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "WaitFor";
    }
}
