package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>pages at most n</code>: the most entries a crawl fetches.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param most   the most entries
 */
public record Pages(Span span, Trivia trivia, IntegerLiteral most) implements CrawlLine {
}
