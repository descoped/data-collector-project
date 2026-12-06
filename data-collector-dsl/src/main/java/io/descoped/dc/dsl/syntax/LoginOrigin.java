package io.descoped.dc.dsl.syntax;

/**
 * <code>for origin</code> in a login: an origin beside the source's that the headers of the login may go to.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param origin the origin, or {@code null} after a mistake
 */
public record LoginOrigin(Span span, Trivia trivia, Value origin) implements Statement {
}
