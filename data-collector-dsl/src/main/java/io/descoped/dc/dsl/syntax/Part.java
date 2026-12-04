package io.descoped.dc.dsl.syntax;

/**
 * <code>part name file value = value charset "c"</code>, the <code>file</code> and <code>charset</code> optional: one
 * part of a multipart body.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param name    the name of the part
 * @param file    the file name, or {@code null}
 * @param value   the value
 * @param charset the charset, or {@code null}
 */
public record Part(Span span, Trivia trivia, Name name, Value file, Value value, StringLiteral charset)
        implements RequestLine {
}
