package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Map;
import java.util.Objects;

/**
 * A step that stores the document under a key in the content of the item at hand, with state.
 *
 * @param key   the key the document is stored under
 * @param state the state stored with it, the value by name, in the order written
 */
public record StoreStep(Value key, Map<String, Value> state) implements Step {

    /**
     * Creates the step, with an unmodifiable copy of its state, in the order given.
     *
     * @param key   the key
     * @param state the state by name
     * @throws NullPointerException     if a part is {@code null}, or the state holds {@code null}
     * @throws IllegalArgumentException if a name of the state is blank
     */
    public StoreStep {
        Objects.requireNonNull(key, "key");
        state = ModelCollections.map(state, "state");
    }

    /**
     * {@code Store}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Store";
    }

    /**
     * The names of the state, without the key or a value of the state: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[state=" + state.keySet() + "]";
    }
}
