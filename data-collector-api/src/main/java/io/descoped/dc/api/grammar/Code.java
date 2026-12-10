package io.descoped.dc.api.grammar;

import java.util.Objects;

/**
 * A code of a diagnostic a connector gives, with what it means: {@code <connector>.<words>}, such as
 * {@code catalog.out-of-range}.
 *
 * @param code    the code
 * @param meaning what it means, in one sentence
 */
public record Code(String code, String meaning) {

    /**
     * Creates the code.
     *
     * @param code    the code
     * @param meaning the meaning
     * @throws NullPointerException if either is {@code null}
     */
    public Code {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(meaning, "meaning");
    }
}
