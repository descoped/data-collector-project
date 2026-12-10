package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>profile fapi 2</code> in an <code>oauth</code> login: the profile it must meet.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param name    the name of the profile, <code>fapi</code>
 * @param version its version, <code>2</code>
 */
public record Profile(Span span, Trivia trivia, String name, long version) implements OAuthLine {
}
