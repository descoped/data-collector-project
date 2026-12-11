package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.JourneyStep;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>next name = query</code>, with <code>+ n</code> or <code>- n</code> after the query when a whole number is
 * added to it: the paging value of the next page of a feed, or, in a request of a login, a value of the login.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the value
 * @param query  the query
 * @param offset the whole number added to the query's value, or {@code null}
 */
public record Next(Span span, Trivia trivia, Name name, Query query, Offset offset) implements FeedLine, AuthStep, JourneyStep {
}
