package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.auth.RequestAuth;
import io.descoped.dc.dsl.crawl.FollowLinks;
import io.descoped.dc.dsl.crawl.Keep;
import io.descoped.dc.dsl.crawl.Pages;
import io.descoped.dc.dsl.crawl.Revisit;
import io.descoped.dc.dsl.crawl.RobotsAllow;
import io.descoped.dc.dsl.crawl.Sitemaps;
import io.descoped.dc.dsl.crawl.Within;


/**
 * A line of the block of a <code>crawl</code>: its login, the fetcher of its HTML pages, a prefix of its scope, its
 * sitemaps, the links it follows, the kinds it keeps, its bound, when a recrawl asks again, or an override of
 * robots.txt.
 */
public sealed interface CrawlLine extends Statement permits RequestAuth, FetchWith, Within, Sitemaps, FollowLinks,
        Keep, Pages, Revisit, RobotsAllow {
}
