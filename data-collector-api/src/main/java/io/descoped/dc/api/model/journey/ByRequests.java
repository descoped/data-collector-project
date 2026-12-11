package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * The walk of a {@link Journey} by requests, with no browser: its requests run in order, one at a time, each on what
 * the requests before it read ({@link JourneyRequest#next()}), each perhaps sent again until its answer says so
 * ({@link AnswerWait}); the steps of the journey then run on the answer of the last, and see every value the requests
 * read, as a function's steps see its parameters. What it has done is kept, so a later run goes on after the last
 * request done, and the source may refuse what a run goes on from ({@code restart}).
 *
 * @param requests the requests, in order; at least one
 * @param restart  the statuses with which the source refuses the first request a run goes on with, which start the
 *                 journey over at its first request, or {@code null} for none
 */
public record ByRequests(List<JourneyRequest> requests, Restart restart) implements Journey.Walk {

    /**
     * Creates the walk, with an unmodifiable copy of its requests, in the order given.
     *
     * @param requests the requests
     * @param restart  the statuses that start the journey over, or {@code null}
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
     * How many requests it has and whether it restarts, without a URL or a value: each may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[requests=" + requests.size() + ", restart=" + (restart != null) + "]";
    }
}
