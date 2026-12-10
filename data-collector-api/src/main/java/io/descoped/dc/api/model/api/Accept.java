package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * Answers a {@link Request} accepts: a response whose status is in one of the codes is accepted, and, when the accept
 * has a {@link AcceptWhen}, only if its query gives one of its values.
 *
 * @param codes the ranges of status codes, in the order written; at least one
 * @param when  what the response body must give as well, or {@code null} for nothing
 */
public record Accept(List<StatusRange> codes, AcceptWhen when) {

    /**
     * Creates the accept, with an unmodifiable copy of its codes, in the order given.
     *
     * @param codes the ranges of status codes
     * @param when  what the response body must give as well, or {@code null}
     * @throws NullPointerException     if the codes are {@code null} or hold {@code null}
     * @throws IllegalArgumentException if there are no codes
     */
    public Accept {
        codes = ModelCollections.list(codes, "codes");
        if (codes.isEmpty()) {
            throw new IllegalArgumentException("codes is empty");
        }
    }
}
