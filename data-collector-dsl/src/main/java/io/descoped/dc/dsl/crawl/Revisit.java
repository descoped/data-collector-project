package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>revisit after n days</code>: how long a recrawl takes an unchanged entry of a sitemap for unchanged without
 * asking for it.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param days   the days
 */
public record Revisit(Span span, Trivia trivia, IntegerLiteral days) implements CrawlLine {
}
