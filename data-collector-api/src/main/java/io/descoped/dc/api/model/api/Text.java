package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Value;

import java.util.Objects;

/**
 * A body of plain text.
 *
 * @param value the text
 */
public record Text(Value value) implements RequestBody {

    /**
     * Creates the body.
     *
     * @param value the text
     * @throws NullPointerException if the text is {@code null}
     */
    public Text {
        Objects.requireNonNull(value, "value");
    }
}
