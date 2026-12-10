package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>issuer value</code> in an <code>oauth</code> login: the issuer identifier of the authorization server.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the issuer, or {@code null} after a mistake
 */
public record Issuer(Span span, Trivia trivia, Value value) implements OAuthLine {
}
