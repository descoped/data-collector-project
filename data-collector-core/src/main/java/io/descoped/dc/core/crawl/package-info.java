/**
 * The crawl of the language's {@code crawl} feature: its run ({@link io.descoped.dc.core.crawl.CrawlLoop}, the start of
 * its specification, which the engine calls through {@link io.descoped.dc.core.engine.StartRun}), filled in and
 * checked before anything is sent ({@link io.descoped.dc.core.crawl.CrawlPlan}, with the operator's
 * {@link io.descoped.dc.core.crawl.CrawlSettings}), its frontier, records and commits, and its checks
 * ({@link io.descoped.dc.core.crawl.CrawlChecks}, with the codes of
 * {@link io.descoped.dc.core.crawl.CrawlCodes}), which the compile calls.
 * <p>
 * And what a crawl stands on: the readers of the two standards a crawl starts from, {@code robots.txt} ({@link
 * io.descoped.dc.core.crawl.RobotsTxt}, RFC 9309) and sitemaps ({@link io.descoped.dc.core.crawl.SitemapReader},
 * sitemaps.org), the canonical form of its URLs ({@link io.descoped.dc.core.crawl.CanonicalUrl}, rule 1) and its scope
 * ({@link io.descoped.dc.core.crawl.Scope}). They read what they are given and fetch nothing. The readers read what a
 * site wrote, so each has a bound on what it reads, and nothing of a document's content is in a message of theirs or
 * in a log.
 * <p>
 * It takes from {@code engine} (the stream, the requests, the listings) and from {@code value}; only
 * {@code ModelEngine}, which puts a run together in {@code executor}, and the compile name it. Not exported.
 */
package io.descoped.dc.core.crawl;
