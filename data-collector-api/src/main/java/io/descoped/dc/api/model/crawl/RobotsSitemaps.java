package io.descoped.dc.api.model.crawl;

/**
 * The sitemaps the robots.txt of each origin of a crawl's scope lists with its {@code Sitemap:} lines, in the order of
 * the scope and of each file.
 */
public record RobotsSitemaps() implements SitemapSource {
}
