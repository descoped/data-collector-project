package io.descoped.dc.dsl.syntax;

/**
 * <code>audience value</code> in an identity.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the audience
 */
public record Audience(Span span, Trivia trivia, Value value) implements JwtLine {
}
