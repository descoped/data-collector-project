package io.descoped.dc.api.plan;

import java.util.Objects;

/**
 * A finding of a compile: an error, which stops the specification from running, or a warning. It names where it is
 * by the step's address and the field, never by a node's text: a node may hold a secret, so neither the message nor
 * {@link #toString()} prints one. The texts a message shows are a wrong expression of the specification: from its
 * <code>${</code> to its closing brace, or the whole text of a field that is evaluated as one expression; and a query
 * of the specification that does not compile, whole. An
 * expression that nothing closes is named by its offset and not shown: what follows its <code>${</code> is the rest
 * of the field, which may be a credential. No value a run gives, and no part of a variable given to the worker, is
 * ever in a diagnostic: such a variable is a value, which is never compiled.
 *
 * @param severity the severity
 * @param code     a short, stable text that names the kind of finding, such as {@code execute.unknown-function}
 * @param address  the address of the step, or {@code null} when the finding is about the whole specification
 * @param field    the field of the step (a record component name), or {@code null}
 * @param range    the offsets inside the field's text, for a finding about a field of a step; the offsets in the
 *                 file that the origin names, for a finding of a front end that reads a file, which has no address
 *                 and no field; or {@code null} when the finding is about the whole field
 * @param message  the message, for people
 * @param origin   where the field was written, which a front end fills, or {@code null}
 */
public record Diagnostic(Severity severity, String code, StepAddress address, String field, Range range,
                         String message, Origin origin) {

    /**
     * Creates a diagnostic.
     *
     * @param severity the severity
     * @param code     the code
     * @param address  the address of the step, or {@code null}
     * @param field    the field, or {@code null}
     * @param range    the offsets inside the field's text, or in the file when there is no field, or {@code null}
     * @param message  the message
     * @param origin   where the field was written, or {@code null}
     * @throws NullPointerException if the severity, the code or the message is {@code null}
     */
    public Diagnostic {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }

    /**
     * An error at a step's field, with no range and no origin.
     *
     * @param code    the code
     * @param address the address of the step, or {@code null} for the whole specification
     * @param field   the field, or {@code null}
     * @param message the message
     * @return the diagnostic
     */
    public static Diagnostic error(String code, StepAddress address, String field, String message) {
        return new Diagnostic(Severity.ERROR, code, address, field, null, message, null);
    }

    /**
     * A warning at a step's field, with no range and no origin.
     *
     * @param code    the code
     * @param address the address of the step, or {@code null} for the whole specification
     * @param field   the field, or {@code null}
     * @param message the message
     * @return the diagnostic
     */
    public static Diagnostic warning(String code, StepAddress address, String field, String message) {
        return new Diagnostic(Severity.WARNING, code, address, field, null, message, null);
    }

    /**
     * Whether this is an error.
     *
     * @return {@code true} for an error
     */
    public boolean isError() {
        return severity == Severity.ERROR;
    }

    /**
     * The severity, the code, the address with the field, and the message, as one line.
     *
     * @return the text
     */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();
        text.append(severity).append(' ').append(code).append(' ')
                .append(address == null ? "(specification)" : address.toString());
        if (field != null) {
            text.append(" (").append(field).append(')');
        }
        if (range != null) {
            text.append(" [").append(range.start()).append('-').append(range.end()).append(']');
        }
        if (origin != null) {
            text.append(" at ").append(origin);
        }
        return text.append(": ").append(message).toString();
    }

    /**
     * The severity of a diagnostic.
     */
    public enum Severity {
        /**
         * The specification does not run.
         */
        ERROR,
        /**
         * The specification runs, but probably not as its author meant.
         */
        WARNING
    }

    /**
     * Offsets inside a field's text, or, for a finding with no address and no field, in the file its origin names.
     *
     * @param start the offset of the first character
     * @param end   the offset after the last character
     */
    public record Range(int start, int end) {
    }

    /**
     * Where a field was written.
     *
     * @param file   the file
     * @param line   the line, from 1
     * @param column the column, from 1
     */
    public record Origin(String file, int line, int column) {
        /**
         * The file, the line and the column, as {@code file:line:column}.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return file + ":" + line + ":" + column;
        }
    }
}
