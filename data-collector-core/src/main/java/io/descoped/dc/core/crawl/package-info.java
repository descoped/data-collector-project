/**
 * The readers of the two standards a crawl starts from: {@code robots.txt} ({@link
 * io.descoped.dc.core.crawl.RobotsTxt}, RFC 9309) and sitemaps ({@link io.descoped.dc.core.crawl.SitemapReader},
 * sitemaps.org). They read what they are given and fetch nothing. Both read what a site wrote, so each has a bound on
 * what it reads, and nothing of a document's content is in a message of theirs or in a log.
 */
package io.descoped.dc.core.crawl;
