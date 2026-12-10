package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>claim name = value</code> in an <code>oauth</code> login: a further claim of its grant.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the claim
 * @param value  its value
 */
public record Claim(Span span, Trivia trivia, Name name, Value value) implements OAuthLine {
}
