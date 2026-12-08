package io.descoped.dc.dsl.syntax;

/**
 * A line of the block of a <code>crawl</code>: its login, the fetcher of its HTML pages, a prefix of its scope, its
 * sitemaps, the links it follows, the kinds it keeps, its bound, when a recrawl asks again, or an override of
 * robots.txt.
 */
public sealed interface CrawlLine extends Statement permits RequestAuth, FetchWith, Within, Sitemaps, FollowLinks,
        Keep, Pages, Revisit, RobotsAllow {
}
