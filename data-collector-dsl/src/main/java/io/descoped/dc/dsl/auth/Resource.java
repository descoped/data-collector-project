package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>resource value</code> in an <code>oauth</code> login: a resource indicator.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the resource, or {@code null} after a mistake
 */
public record Resource(Span span, Trivia trivia, Value value) implements OAuthLine {
}
