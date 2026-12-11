package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Query;

import java.util.Objects;

/**
 * A step of a journey in a browser ({@link InBrowser}) that clicks the first element its selector matches.
 *
 * @param target the selector of the element
 */
public record Click(Query target) implements BrowserStep {

    /**
     * Creates the step.
     *
     * @param target the selector of the element
     * @throws NullPointerException if the selector is {@code null}
     */
    public Click {
        Objects.requireNonNull(target, "target");
    }

    /**
     * {@code Click}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Click";
    }

    /**
     * The kind, without the selector.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Click[]";
    }
}
