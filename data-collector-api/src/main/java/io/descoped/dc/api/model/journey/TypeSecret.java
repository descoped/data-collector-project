package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Secret;

import java.util.Objects;

/**
 * A step of a journey in a browser ({@link InBrowser}) that types a secret into the first element its selector
 * matches, as a person types it. Only a secret is typed, by its name: never a literal, a parameter, a setting or a call. The secret goes only to a
 * page and a frame of an origin the operator binds it to.
 *
 * @param target the selector of the field
 * @param secret the secret, by its name
 */
public record TypeSecret(Query target, Secret secret) implements BrowserStep {

    /**
     * Creates the step.
     *
     * @param target the selector of the field
     * @param secret the secret
     * @throws NullPointerException if a part is {@code null}
     */
    public TypeSecret {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(secret, "secret");
    }

    /**
     * {@code TypeSecret}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "TypeSecret";
    }

    /**
     * The kind, without the selector or the name of the secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "TypeSecret[]";
    }
}
