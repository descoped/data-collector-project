package io.descoped.dc.dsl.syntax;

/**
 * <code>next name = query</code>: the paging value of the next page of a feed, or, in a request of a login, a value of
 * the login.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the value
 * @param query  the query
 */
public record Next(Span span, Trivia trivia, Name name, Query query) implements FeedLine, AuthStep {
}
