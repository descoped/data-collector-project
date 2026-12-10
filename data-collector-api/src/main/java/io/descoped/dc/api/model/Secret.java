package io.descoped.dc.api.model;

import io.descoped.dc.api.model.core.ModelCollections;
import io.descoped.dc.api.model.core.TemplateText;

/**
 * A secret of the worker's secrets provider, written {@code secret 'name'}: read by its name into guarded memory where
 * a text is filled in, and secret wherever it goes: a name whose value is one, and a header that holds one, are masked
 * as every secret is. It is a value, never an argument of a call; {@link Setting} is for what is not secret.
 *
 * @param name the name of the secret in the secrets provider
 */
public record Secret(String name) implements Value {

    /**
     * Creates the secret.
     *
     * @param name the name
     * @throws NullPointerException     if the name is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Secret {
        ModelCollections.name(name, "name");
    }

    /**
     * The secret as the text language writes it: {@code secret 'name'}, a quote in the name written twice.
     *
     * @return the text
     */
    @Override
    public String text() {
        return "secret " + TemplateText.quote(name);
    }
}
