package io.descoped.dc.api.fetch;

import java.net.URI;
import java.util.Objects;

/**
 * What a {@link Session} waits for: the URL of the top document starts with a URL ({@link Url}), the page shows a text
 * ({@link Text}), or the page has an element a CSS selector matches ({@link Element}).
 */
public sealed interface SessionWait permits SessionWait.Url, SessionWait.Text, SessionWait.Element {

    /**
     * The URL of the top document starts with a URL.
     *
     * @param prefix the start of the URL, absolute
     */
    record Url(URI prefix) implements SessionWait {

        /**
         * Creates the condition.
         *
         * @param prefix the start of the URL
         * @throws NullPointerException if the URL is {@code null}
         */
        public Url {
            Objects.requireNonNull(prefix, "prefix");
        }
    }

    /**
     * The page shows a text: the text content of its body holds it.
     *
     * @param text the text
     */
    record Text(String text) implements SessionWait {

        /**
         * Creates the condition.
         *
         * @param text the text
         * @throws NullPointerException if the text is {@code null}
         */
        public Text {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * The page has an element a CSS selector matches.
     *
     * @param selector the selector
     */
    record Element(String selector) implements SessionWait {

        /**
         * Creates the condition.
         *
         * @param selector the selector
         * @throws NullPointerException if the selector is {@code null}
         */
        public Element {
            Objects.requireNonNull(selector, "selector");
        }
    }
}
