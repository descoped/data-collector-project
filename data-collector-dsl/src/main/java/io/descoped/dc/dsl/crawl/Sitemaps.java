package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>sitemaps from source, ...</code>: where the sitemaps of a crawl come from, in the order they are read.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param sources the sources of sitemaps, in order
 */
public record Sitemaps(Span span, Trivia trivia, List<SitemapSource> sources) implements CrawlLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span    where it is in the text
     * @param trivia  the comments and blank lines around it
     * @param sources the sources of sitemaps, in order
     */
    public Sitemaps {
        sources = List.copyOf(sources);
    }
}
