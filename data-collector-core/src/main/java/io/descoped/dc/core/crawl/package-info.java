/**
 * What a crawl stands on: the readers of the two standards a crawl starts from, {@code robots.txt} ({@link
 * io.descoped.dc.core.crawl.RobotsTxt}, RFC 9309) and sitemaps ({@link io.descoped.dc.core.crawl.SitemapReader},
 * sitemaps.org), the canonical form of its URLs ({@link io.descoped.dc.core.crawl.CanonicalUrl}, rule 1) and its scope
 * ({@link io.descoped.dc.core.crawl.Scope}). They read what they are given and fetch nothing. The readers read what a
 * site wrote, so each has a bound on what it reads, and nothing of a document's content is in a message of theirs or
 * in a log.
 */
package io.descoped.dc.core.crawl;
