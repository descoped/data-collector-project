package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * Where sitemaps come from, after <code>sitemaps from</code>: <code>robots</code>, or the URL of a sitemap.
 */
public sealed interface SitemapSource extends SyntaxNode permits RobotsSitemaps, SitemapUrl {
}
