package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * A function that prepares what {@code api} reads, a word of the feature {@code journey}: steps in the order written,
 * one at a time, each on what the step before left, then the steps of {@code api}, the hand-over, which run on the
 * page or the answer the journey ends on, as a request runs its steps on its response. Its walk is one of two kinds: in
 * a browser session ({@link InBrowser}), or by requests ({@link ByRequests}), whose values the steps of the hand-over
 * see. A journey takes no parameters and is the start of its specification.
 *
 * @param id    the function's id
 * @param walk  how it walks: in a browser, or by requests
 * @param steps the steps of {@code api} that run on the page or the answer it ends on, in order
 */
public record Journey(String id, Walk walk, List<Step> steps) implements Function {

    /**
     * How a journey walks: its steps in a browser session ({@link InBrowser}), or its requests ({@link ByRequests}).
     * A journey is one kind or the other.
     */
    public sealed interface Walk permits InBrowser, ByRequests {

        /**
         * The kind, the name a message shows for it.
         *
         * @return the kind
         */
        String kind();
    }

    /**
     * Creates the journey, with an unmodifiable copy of its steps, in the order given.
     *
     * @param id    the function's id
     * @param walk  how it walks
     * @param steps the steps of the hand-over
     * @throws NullPointerException     if a part is {@code null}, or the list holds {@code null}
     * @throws IllegalArgumentException if the id is blank
     */
    public Journey {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(walk, "walk");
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
     * The walk in a browser, or {@code null} when the journey walks by requests.
     *
     * @return the walk in a browser, or {@code null}
     */
    public InBrowser inBrowser() {
        return walk instanceof InBrowser browser ? browser : null;
    }

    /**
     * The walk by requests, or {@code null} when the journey walks in a browser.
     *
     * @return the walk by requests, or {@code null}
     */
    public ByRequests byRequests() {
        return walk instanceof ByRequests requests ? requests : null;
    }

    /**
     * The id, the walk and how many steps it hands over to, without a URL, a selector or a value: each may read a
     * parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[id=" + id + ", walk=" + walk + ", steps=" + steps.size() + "]";
    }
}
