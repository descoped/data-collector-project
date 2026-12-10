package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>robots allow prefix</code>: a prefix of a crawl whose URLs are fetched although robots.txt disallows them.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param prefix the prefix
 */
public record RobotsAllow(Span span, Trivia trivia, Value prefix) implements CrawlLine {
}
