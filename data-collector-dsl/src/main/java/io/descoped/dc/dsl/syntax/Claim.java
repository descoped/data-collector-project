package io.descoped.dc.dsl.syntax;

/**
 * <code>claim name = value</code> in an identity: one more claim.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the claim
 * @param value  the value
 */
public record Claim(Span span, Trivia trivia, Name name, Value value) implements JwtLine {
}
