package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.ConnectorLine;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>auth name</code> in a request, a feed or a crawl: the login whose session its requests send.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the login
 */
public record RequestAuth(Span span, Trivia trivia, Name name) implements RequestLine, CrawlLine, ConnectorLine {
}
