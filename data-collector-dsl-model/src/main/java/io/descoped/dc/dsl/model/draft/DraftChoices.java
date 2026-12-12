package io.descoped.dc.dsl.model.draft;

import java.util.Objects;

/**
 * What a person chose for a draft besides its resources, which a reader is given: the id of the specification and its
 * topic.
 *
 * @param id    the id of the specification, a name of the language such as {@code GRAPH-USERS}
 * @param topic the topic, or {@code null} for the id in lower case
 */
public record DraftChoices(String id, String topic) {

    /**
     * Creates the choices.
     *
     * @param id    the id
     * @param topic the topic, or {@code null}
     * @throws NullPointerException     if the id is {@code null}
     * @throws IllegalArgumentException if the id or the topic is blank
     */
    public DraftChoices {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || (topic != null && topic.isBlank())) {
            throw new IllegalArgumentException("the id and the topic are not blank");
        }
    }
}
