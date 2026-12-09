package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.core.CrawlOracle.Simulation;
import io.descoped.dc.core.CrawlShape.SitePage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A made-up crawl: a site and the crawl of it ({@link CrawlShape}), with the fault of its first run, made from a seed
 * and a number ({@link CaseGenerator#crawl}).
 *
 * @param seed   the seed
 * @param number the number of the case
 * @param shape  the site and the crawl
 * @param fault  the fault of the first run
 */
record GeneratedCrawl(long seed, int number, CrawlShape shape, CrawlFault fault) {

    /**
     * The text of the case's specification.
     *
     * @return the text
     */
    String text() {
        return shape.text(fault.kind() == CrawlFault.Kind.BLOCK);
    }

    /**
     * The pages of the site as a run sees them: the first run with its fault, the resume without.
     *
     * @param first whether it is the first run
     * @return the pages
     */
    Map<String, SitePage> pages(boolean first) {
        if (!first || fault.urls().isEmpty()) {
            return shape.pages();
        }
        Map<String, SitePage> pages = new LinkedHashMap<>(shape.pages());
        SitePage answer = SitePage.status(fault.kind() == CrawlFault.Kind.BLOCK ? CrawlShape.BLOCK_STATUS : 500);
        fault.urls().forEach(url -> pages.put(url, answer));
        return pages;
    }

    /**
     * The case with another shape and fault, its seed and number kept: a smaller case of it.
     *
     * @param other      the shape
     * @param otherFault the fault
     * @return the case
     */
    GeneratedCrawl with(CrawlShape other, CrawlFault otherFault) {
        return new GeneratedCrawl(seed, number, other, otherFault);
    }

    /**
     * What the case has, by name, for the count of what the made-up crawls cover ({@link CaseCoverage}): its crawl's
     * lines, its places and its fault, and what the reference says a run without the fault gives: each outcome of an
     * entry, each fate of a link, each outcome of a sitemap.
     *
     * @return the names
     */
    List<String> features() {
        List<String> features = new ArrayList<>();
        boolean sitemaps = !shape.sitemapSources().isEmpty();
        features.add(sitemaps && shape.depth() > 0 ? "sitemaps and links" : sitemaps ? "sitemaps" : "links");
        if (shape.files()) {
            features.add("two origins");
        }
        if (shape.except()) {
            features.add("except");
        }
        if (shape.region()) {
            features.add("region");
        }
        if (shape.keep()) {
            features.add("keep");
        }
        if (shape.most() > 0) {
            features.add("pages at most");
        }
        if (shape.override()) {
            features.add("override");
        }
        features.add("places " + shape.threads());
        features.add("fault " + fault.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '));
        Simulation plain = CrawlOracle.plain(shape);
        for (CrawlOracle.Message message : plain.stream()) {
            JsonNode crawlRecord = message.crawlRecord();
            features.add("outcome " + crawlRecord.get("outcome").asText()
                    + (crawlRecord.has("code") ? " " + crawlRecord.get("code").asText() : ""));
            if (crawlRecord.has("robots")) {
                features.add("robots overridden");
            }
            if (crawlRecord.has("links")) {
                crawlRecord.get("links").get("listed")
                        .forEach(link -> features.add("fate " + link.get("fate").asText()));
            }
        }
        JsonNode seeding = plain.commits().getFirst();
        if (seeding.has("sitemaps")) {
            seeding.get("sitemaps").forEach(report -> features.add("sitemap " + report.get("outcome").asText()));
        }
        shape.sitemaps().values().forEach(sitemap -> features.add("sitemap "
                + (sitemap.gzip() ? "gzip" : sitemap.form().name().toLowerCase(Locale.ROOT))));
        if (plain.commits().stream().anyMatch(commit -> commit.has("seen"))) {
            features.add("a redirect's final URL seen");
        }
        if (plain.commits().size() > 3) {
            features.add("more than two batches");
        }
        if (plain.commits().stream().anyMatch(commit -> commit.has("batch")
                && commit.get("batch").get(1).asInt() - commit.get("batch").get(0).asInt() == CrawlOracle.BATCH)) {
            features.add("a whole batch");
        }
        if (plain.stream().size() > 2 * CrawlOracle.BATCH) {
            features.add("more than two batches of entries");
        }
        if (fault.kind() == CrawlFault.Kind.STOP && fault.at() <= plain.seedingRequests()) {
            features.add("a stop in the seeding");
        }
        return features.stream().distinct().toList();
    }

    /**
     * The case as a failure shows it: its text, its site and its fault.
     *
     * @return the text
     */
    String describe() {
        return "text:\n" + text() + "site:\n" + shape.describe() + "fault: " + fault;
    }

    @Override
    public String toString() {
        return "crawl case " + number + " of seed " + seed + " (-D" + CaseGenerator.SEED_PROPERTY + "=" + seed
                + " -D" + CaseGenerator.CRAWL_PROPERTY + "=" + number + ")";
    }
}
