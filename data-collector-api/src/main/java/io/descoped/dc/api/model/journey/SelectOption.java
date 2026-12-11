package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Value;

import java.util.Objects;

/**
 * A step of a journey in a browser ({@link InBrowser}) that chooses the option of a value in the first
 * {@code select} element its selector matches.
 *
 * @param target the selector of the select element
 * @param option the value of the option; not secret
 */
public record SelectOption(Query target, Value option) implements BrowserStep {

    /**
     * Creates the step.
     *
     * @param target the selector of the select element
     * @param option the value of the option
     * @throws NullPointerException if a part is {@code null}
     */
    public SelectOption {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(option, "option");
    }

    /**
     * {@code SelectOption}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "SelectOption";
    }

    /**
     * The kind, without the selector or the value: it may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SelectOption[]";
    }
}
