package io.descoped.dc.api.model.crawl;

/**
 * Where the sitemaps of a {@link Crawl} come from: the {@code Sitemap:} lines of the robots.txt of each origin of its
 * scope ({@link RobotsSitemaps}), or the URL of a sitemap ({@link SitemapUrl}).
 */
public sealed interface SitemapSource permits RobotsSitemaps, SitemapUrl {
}
