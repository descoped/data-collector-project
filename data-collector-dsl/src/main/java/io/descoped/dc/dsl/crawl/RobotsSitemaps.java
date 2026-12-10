package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.Span;


/**
 * <code>robots</code> after <code>sitemaps from</code>: the sitemaps the robots.txt of each origin of the scope lists.
 *
 * @param span where it is in the text
 */
public record RobotsSitemaps(Span span) implements SitemapSource {
}
