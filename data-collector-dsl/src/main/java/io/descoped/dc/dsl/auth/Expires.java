package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>expires after query seconds</code> in a request of a login: when the values of the login expire, in seconds
 * from the start of the login, as the query reads it from the answer.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param seconds the query that gives the seconds
 */
public record Expires(Span span, Trivia trivia, Query seconds) implements AuthStep {
}
