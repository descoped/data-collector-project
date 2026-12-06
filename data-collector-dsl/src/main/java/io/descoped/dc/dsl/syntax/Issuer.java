package io.descoped.dc.dsl.syntax;

/**
 * <code>issuer value</code> in an <code>oauth</code> login: the issuer identifier of the authorization server.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the issuer, or {@code null} after a mistake
 */
public record Issuer(Span span, Trivia trivia, Value value) implements OAuthLine {
}
