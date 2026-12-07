package io.descoped.dc.core.crawl;

import java.net.URI;

/**
 * One entry of a sitemap: a page of a {@code urlset} or a list of URLs, or a sitemap of an index.
 *
 * @param loc     the absolute {@code http} or {@code https} URL, which prints as the sitemap writes it
 * @param lastmod when it last changed, or {@code null} when the sitemap does not say so in a form that can be read
 */
public record SitemapEntry(URI loc, LastModified lastmod) {
}
