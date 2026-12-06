package io.descoped.dc.dsl.language;

import java.util.Objects;

/**
 * A code of a diagnostic a feature can give, and what is wrong when it is given.
 *
 * @param code    the code, such as {@code syntax.expected}
 * @param meaning what is wrong, in one sentence
 */
public record DiagnosticCode(String code, String meaning) {

    /**
     * Creates the code.
     *
     * @param code    the code
     * @param meaning the meaning
     */
    public DiagnosticCode {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(meaning, "meaning");
    }
}
