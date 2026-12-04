package io.descoped.dc.dsl.syntax;

/**
 * Where a node or a comment is in the text.
 *
 * @param start  the offset of its first character, from 0
 * @param end    the offset after its last character
 * @param line   the line of its first character, from 1
 * @param column the column of its first character, from 1, counted in UTF-16 units as {@link String} does
 */
public record Span(int start, int end, int line, int column) {
}
