package io.descoped.dc.dsl.syntax;

/**
 * <code>bundle "b"</code> in an identity: the bundle that holds the key.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param bundle the name of the bundle
 */
public record Bundle(Span span, Trivia trivia, StringLiteral bundle) implements JwtLine {
}
