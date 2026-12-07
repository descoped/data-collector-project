package io.descoped.dc.dsl.syntax;

/**
 * <code>auth name</code> in a request, a feed or a crawl: the login whose session its requests send.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the login
 */
public record RequestAuth(Span span, Trivia trivia, Name name) implements RequestLine, CrawlLine {
}
