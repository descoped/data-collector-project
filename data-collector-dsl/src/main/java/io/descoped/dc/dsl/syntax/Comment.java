package io.descoped.dc.dsl.syntax;

/**
 * A comment: <code>//</code> to the end of its line.
 *
 * @param span             where it is in the text
 * @param text             the comment as written, from <code>//</code> to the end of the line, the line end not
 * included
 * @param blankLinesBefore the blank lines directly before it, when it stands on a line of its own; 0 otherwise
 */
public record Comment(Span span, String text, int blankLinesBefore) {
}
