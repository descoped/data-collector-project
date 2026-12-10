package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>level value</code> in an <code>oauth</code> login of the authorization code grant: the authentication context
 * class it asks for and requires in the ID token.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the level, or {@code null} after a mistake
 */
public record Level(Span span, Trivia trivia, Value value) implements OAuthLine {
}
