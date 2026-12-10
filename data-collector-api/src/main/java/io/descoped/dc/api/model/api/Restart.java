package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;

/**
 * {@code restart when status n}: the statuses with which a source refuses where a feed's pass starts from what an
 * earlier pass left (a carried delta that expired, a page it no longer has). Such an answer to the first request of
 * the pass starts a new pass, which replaces it: from the start of the pass, or from the text's start without carried
 * values when the refused request was the pass's first. A second refusal in a run fails it.
 *
 * @param statuses the statuses, each a 4xx or a 5xx, in the order written
 */
public record Restart(List<Integer> statuses) {

    /**
     * Creates the line.
     *
     * @param statuses the statuses
     * @throws NullPointerException if the list or a status is {@code null}
     */
    public Restart {
        statuses = ModelCollections.list(statuses, "statuses");
    }
}
