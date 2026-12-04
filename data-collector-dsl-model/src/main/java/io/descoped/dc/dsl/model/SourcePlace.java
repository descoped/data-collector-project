package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.Diagnostic;

import java.util.Objects;

/**
 * A place in the text of a specification: the file, the line and the column where it starts, and its offsets.
 *
 * @param file   the name of the file, as the caller of {@link SpecificationReader} gave it
 * @param line   the line of its first character, from 1
 * @param column the column of its first character, from 1, counted in UTF-16 units as {@link String} does
 * @param start  the offset of its first character in the text, from 0
 * @param end    the offset after its last character
 */
public record SourcePlace(String file, int line, int column, int start, int end) {

    /**
     * Creates a place.
     *
     * @param file   the file
     * @param line   the line
     * @param column the column
     * @param start  the offset of the first character
     * @param end    the offset after the last character
     * @throws NullPointerException if the file is {@code null}
     */
    public SourcePlace {
        Objects.requireNonNull(file, "file");
    }

    /**
     * The file, the line and the column, as a diagnostic's origin.
     *
     * @return the origin
     */
    public Diagnostic.Origin origin() {
        return new Diagnostic.Origin(file, line, column);
    }

    /**
     * The offsets in the text, as a diagnostic's range.
     *
     * @return the range
     */
    public Diagnostic.Range range() {
        return new Diagnostic.Range(start, end);
    }

    /**
     * The place as {@code file:line:column}.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return file + ":" + line + ":" + column;
    }
}
