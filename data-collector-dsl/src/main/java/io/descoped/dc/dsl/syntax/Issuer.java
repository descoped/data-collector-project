package io.descoped.dc.dsl.syntax;

/**
 * <code>issuer value</code> in an identity.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the issuer
 */
public record Issuer(Span span, Trivia trivia, Value value) implements JwtLine {
}
