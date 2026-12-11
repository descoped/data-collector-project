package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * The walk of a {@link Journey} by requests, with no browser: its requests run in order, one at a time, each on what
 * the requests before it read ({@link JourneyRequest#next()}), each perhaps sent again until its answer says so
 * ({@link AnswerWait}); the steps of the journey then run on the answer of the last, and see every value the requests
 * read, as a function's steps see its parameters.
 *
 * @param requests the requests, in order; at least one
 */
public record ByRequests(List<JourneyRequest> requests) implements Journey.Walk {

    /**
     * Creates the walk, with an unmodifiable copy of its requests, in the order given.
     *
     * @param requests the requests
     * @throws NullPointerException     if the list or a request is {@code null}
     * @throws IllegalArgumentException if there is no request
     */
    public ByRequests {
        requests = ModelCollections.list(requests, "requests");
        if (requests.isEmpty()) {
            throw new IllegalArgumentException("requests is empty");
        }
    }

    /**
     * {@code ByRequests}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "ByRequests";
    }

    /**
     * How many requests it has, without a URL or a value: each may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[requests=" + requests.size() + "]";
    }
}
