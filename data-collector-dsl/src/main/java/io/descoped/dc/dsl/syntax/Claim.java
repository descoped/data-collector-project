package io.descoped.dc.dsl.syntax;

/**
 * <code>claim name = value</code> in an <code>oauth</code> login: a further claim of its grant.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the claim
 * @param value  its value
 */
public record Claim(Span span, Trivia trivia, Name name, Value value) implements OAuthLine {
}
