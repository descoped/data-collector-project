package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>grant jwt bearer</code>, <code>grant client credentials</code>, <code>grant refresh token "name"</code> or
 * <code>grant authorization code through journey</code> in an <code>oauth</code> login: how it gets its token.
 *
 * @param span         where it is in the text
 * @param trivia       the comments and blank lines around it
 * @param kind         the grant
 * @param refreshToken the name of the secret that holds the refresh token, for <code>refresh token</code>; else
 *                     {@code null}
 * @param journey      the name of the journey in whose browser a person logs in, for <code>authorization code</code>;
 *                     else {@code null}
 */
public record Grant(Span span, Trivia trivia, GrantKind kind, StringLiteral refreshToken, Name journey)
        implements OAuthLine {
}
