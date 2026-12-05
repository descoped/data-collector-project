package io.descoped.dc.dsl.syntax;

/**
 * <code>auth name</code> in a request: the login whose headers the request sends.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the login
 */
public record RequestAuth(Span span, Trivia trivia, Name name) implements RequestLine {
}
