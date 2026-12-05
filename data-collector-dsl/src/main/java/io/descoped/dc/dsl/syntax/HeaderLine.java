package io.descoped.dc.dsl.syntax;

/**
 * <code>header name = value</code>: a header of every request, in the block of the source, of one request, in its
 * block, or of a login.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the header
 * @param value  the value
 */
public record HeaderLine(Span span, Trivia trivia, Name name, Value value) implements SourceLine, RequestLine {
}
