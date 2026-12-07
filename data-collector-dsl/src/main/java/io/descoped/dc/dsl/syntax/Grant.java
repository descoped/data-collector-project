package io.descoped.dc.dsl.syntax;

/**
 * <code>grant jwt bearer</code>, <code>grant client credentials</code> or <code>grant refresh token "name"</code> in
 * an <code>oauth</code> login: how it gets its token.
 *
 * @param span         where it is in the text
 * @param trivia       the comments and blank lines around it
 * @param kind         the grant
 * @param refreshToken the name of the secret that holds the refresh token, for <code>refresh token</code>; else
 *                     {@code null}
 */
public record Grant(Span span, Trivia trivia, GrantKind kind, StringLiteral refreshToken) implements OAuthLine {
}
