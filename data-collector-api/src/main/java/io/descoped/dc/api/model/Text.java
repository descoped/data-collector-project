package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A body of plain text.
 *
 * @param value the text
 * @param sign  the grant that is signed before the text is given, or {@code null} for none
 */
public record Text(Value value, Sign sign) implements RequestBody {

    /**
     * Creates the body.
     *
     * @param value the text
     * @param sign  the grant that is signed, or {@code null}
     * @throws NullPointerException if the text is {@code null}
     */
    public Text {
        Objects.requireNonNull(value, "value");
    }
}
