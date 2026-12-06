package io.descoped.dc.dsl.syntax;

/**
 * <code>grant jwt bearer</code> or <code>grant client credentials</code> in an <code>oauth</code> login: how it gets
 * its token.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param kind   the grant
 */
public record Grant(Span span, Trivia trivia, GrantKind kind) implements OAuthLine {
}
