package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.language.SyntaxCodes;

import java.util.Objects;

/**
 * A mistake in a text: what is wrong, where, and a message for people. Every syntax diagnostic is a mistake, so it
 * has no severity. The message never shows the text of a string or a raw literal.
 *
 * @param code    a short, stable text that names what is wrong, one of {@link SyntaxCodes} or of
 *                {@link io.descoped.dc.dsl.language.SpecCodes}
 * @param file    the name of the file the text comes from, as the caller gave it
 * @param span    where the mistake is: the offsets in the text, and the line and column of its start, from 1
 * @param message the message, for people
 */
public record SyntaxDiagnostic(String code, String file, Span span, String message) {

    /**
     * Creates a diagnostic.
     *
     * @param code    the code
     * @param file    the file
     * @param span    where the mistake is
     * @param message the message
     * @throws NullPointerException if any of them is {@code null}
     */
    public SyntaxDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(span, "span");
        Objects.requireNonNull(message, "message");
    }

    /**
     * The diagnostic as one line: {@code file:line:column code: message}.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return file + ":" + span.line() + ":" + span.column() + " " + code + ": " + message;
    }
}
