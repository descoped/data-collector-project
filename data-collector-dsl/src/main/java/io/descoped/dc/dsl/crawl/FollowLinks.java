package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>follow links [in query] to depth n</code>: the links of its pages a crawl follows, and how deep.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param region the query whose matches are the regions of a page where its links are read, or {@code null} for the
 *               whole page
 * @param depth  the most depth
 */
public record FollowLinks(Span span, Trivia trivia, Query region, IntegerLiteral depth) implements CrawlLine {
}
