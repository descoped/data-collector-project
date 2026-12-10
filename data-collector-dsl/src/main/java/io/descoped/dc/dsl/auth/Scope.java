package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>scope value</code> in an <code>oauth</code> login: the scope it asks for.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the scope, or {@code null} after a mistake
 */
public record Scope(Span span, Trivia trivia, Value value) implements OAuthLine {
}
