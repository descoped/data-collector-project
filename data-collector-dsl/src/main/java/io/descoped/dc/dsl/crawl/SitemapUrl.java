package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Value;


/**
 * The URL of a sitemap after <code>sitemaps from</code>.
 *
 * @param span where it is in the text
 * @param url  the URL
 */
public record SitemapUrl(Span span, Value url) implements SitemapSource {
}
