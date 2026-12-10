package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>audience token endpoint</code> in an <code>oauth</code> login: what it signs, its client assertion and its JWT
 * bearer grant, has the issuer's token endpoint as its audience, in place of the issuer.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 */
public record Audience(Span span, Trivia trivia) implements OAuthLine {
}
