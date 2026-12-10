package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>bind dpop</code> or <code>bind tls</code> in an <code>oauth</code> login: how its token is bound to dc.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param kind   the word after <code>bind</code>: <code>dpop</code> or <code>tls</code>
 */
public record Bind(Span span, Trivia trivia, String kind) implements OAuthLine {
}
