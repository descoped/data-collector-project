package io.descoped.dc.api.model;

import java.util.Objects;

/**
 * A body of URL encoded form data.
 *
 * @param value the form data, encoded as it is sent
 * @param sign  the grant that is signed before the form data is given, or {@code null} for none
 */
public record Form(Value value, Sign sign) implements RequestBody {

    /**
     * Creates the body.
     *
     * @param value the form data
     * @param sign  the grant that is signed, or {@code null}
     * @throws NullPointerException if the form data is {@code null}
     */
    public Form {
        Objects.requireNonNull(value, "value");
    }
}
