package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Value;

import java.util.Objects;

/**
 * A body of URL encoded form data.
 *
 * @param value the form data, encoded as it is sent
 */
public record Form(Value value) implements RequestBody {

    /**
     * Creates the body.
     *
     * @param value the form data
     * @throws NullPointerException if the form data is {@code null}
     */
    public Form {
        Objects.requireNonNull(value, "value");
    }
}
