package io.descoped.dc.api.model.auth;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;
import io.descoped.dc.api.model.journey.Journey;

import java.util.List;

/**
 * A login from a {@link Journey}: its session is the cookies the journey's browser holds when its steps in the
 * browser end, for the origin of the source's URL and the origins it lists, read once and kept for the run as a login
 * by requests keeps the cookies of its own answers. It is not renewed in a run.
 *
 * @param id      the login's id
 * @param journey the id of the journey
 * @param origins the origins beside the source's whose cookies it takes and that its session may go to, each a scheme,
 *                a host and an optional port, which the specification's parameters fill in, in the order written
 */
public record JourneyLogin(String id, String journey, List<Value> origins) implements Login {

    /**
     * Creates the login, with an unmodifiable copy of its origins, in the order given.
     *
     * @param id      the login's id
     * @param journey the id of the journey
     * @param origins the further origins of its session
     * @throws NullPointerException     if a part is {@code null}, or the list holds {@code null}
     * @throws IllegalArgumentException if the id or the journey is blank
     */
    public JourneyLogin {
        ModelCollections.name(id, "id");
        ModelCollections.name(journey, "journey");
        origins = ModelCollections.list(origins, "origins");
    }

    /**
     * The id, the journey and how many origins it lists, without an origin: it may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "JourneyLogin[id=" + id + ", journey=" + journey + ", origins=" + origins.size() + "]";
    }
}
