package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>redirect value</code> in an <code>oauth</code> login of the authorization code grant: the client's registered
 * redirect URI, which dc catches in the journey's browser.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the redirect URI, or {@code null} after a mistake
 */
public record Redirect(Span span, Trivia trivia, Value value) implements OAuthLine {
}
