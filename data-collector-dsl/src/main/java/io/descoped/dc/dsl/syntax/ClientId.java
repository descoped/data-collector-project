package io.descoped.dc.dsl.syntax;

/**
 * <code>client id value</code> in an <code>oauth</code> login: the client id.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the client id, or {@code null} after a mistake
 */
public record ClientId(Span span, Trivia trivia, Value value) implements OAuthLine {
}
