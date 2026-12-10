package io.descoped.dc.api.grammar;

import java.util.Objects;

/**
 * What a connector finds wrong in what a text wrote in its block: at a line it was given, and at one of its slots.
 * dc finds the line by the line itself, not by its parts, so a problem names one of the very {@link Line}s the
 * connector was given ({@code connector.unknown-line} otherwise), and its code is one the connector's grammar declares
 * ({@code connector.unknown-code} otherwise).
 *
 * @param line    the line
 * @param slot    the name of the slot the problem is in, or {@code null} for the whole line
 * @param code    the code, one of the connector's {@link FeatureGrammar#codes()}
 * @param message what is wrong, in a sentence that names the slot and never its value: a value may be a setting's
 */
public record Problem(Line line, String slot, String code, String message) {

    /**
     * Creates the problem.
     *
     * @param line    the line
     * @param slot    the slot, or {@code null}
     * @param code    the code
     * @param message the message
     * @throws NullPointerException if a part but the slot is {@code null}
     */
    public Problem {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }
}
