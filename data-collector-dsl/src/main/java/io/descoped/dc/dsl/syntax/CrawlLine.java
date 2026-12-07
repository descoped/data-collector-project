package io.descoped.dc.dsl.syntax;

/**
 * A line of the block of a <code>crawl</code>: its login, a prefix of its scope, its sitemaps, the links it follows,
 * the kinds it keeps, its bound, or an override of robots.txt.
 */
public sealed interface CrawlLine extends Statement permits RequestAuth, Within, Sitemaps, FollowLinks, Keep, Pages,
        RobotsAllow {
}
