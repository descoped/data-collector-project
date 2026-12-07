package io.descoped.dc.core.crawl;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a crawl keeps in its page topic and reads back: its marks, its commit records, their replay into F, the rules
 * of robots with an override, and the seeding of F from sitemaps.
 */
class CrawlRecordsTest {

    private static final String ORIGIN = "https://www.site.test";

    private static CrawlEntry entry(String path) {
        return new CrawlEntry(ORIGIN + path, CrawlEntry.Found.SITEMAP, 0, null, false);
    }

    private static RobotsTxt robots(String text) throws IOException {
        return RobotsTxt.answered(200, new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aMarkIsReadBackAndAFeedsPositionIsNoMark() {
        CrawlMark mark = new CrawlMark("site", "0123456789abcdef", 3);
        assertEquals(mark, CrawlMark.parse(mark.position()));
        assertNull(CrawlMark.parse("{\"feed\":\"f\",\"page\":1}"));
        assertNull(CrawlMark.parse("12"));
        assertNull(CrawlMark.parse(null));
        assertThrows(IllegalArgumentException.class, () -> new CrawlMark("site", "f", 0));
    }

    @Test
    void aCommitRecordIsReadBack() {
        CommitRecord seeding = new CommitRecord(1, null, List.of(
                new CrawlEntry(ORIGIN + "/", CrawlEntry.Found.START, 0, null, false),
                new CrawlEntry(ORIGIN + "/a", CrawlEntry.Found.SITEMAP, 0, "2026-12-01", true)), true,
                List.of(new SitemapReport(ORIGIN + "/sitemap.xml", 0, SitemapReport.Outcome.READ, 200, 1, null),
                        new SitemapReport(ORIGIN + "/gone.xml", 1, SitemapReport.Outcome.GONE, 410, null, null)),
                false);
        assertEquals(seeding, CommitRecord.parse(seeding.json()));
        assertTrue(seeding.isSeeding());
        CommitRecord batch = new CommitRecord(2, new int[]{0, 2}, List.of(), null, List.of(), true);
        assertEquals(batch, CommitRecord.parse(batch.json()));
        assertEquals("{\"rule\":" + CanonicalUrl.RULE + ",\"commit\":2,\"batch\":[0,2],\"appended\":[],\"ended\":true}",
                new String(batch.json(), StandardCharsets.UTF_8));
        assertThrows(IllegalStateException.class, () -> CommitRecord.parse("{\"commit\":1}".getBytes(
                StandardCharsets.UTF_8)), "a record of another rule, or none");
        assertThrows(IllegalStateException.class, () -> CommitRecord.parse("not json".getBytes(
                StandardCharsets.UTF_8)));
    }

    @Test
    void theRecordsReplayF() {
        List<CrawlEntry> entries = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            entries.add(entry("/" + i));
        }
        CrawlReplay replay = new CrawlReplay(new Frontier(100), entries.get(20).position());
        replay.add(new CommitRecord(1, null, entries.subList(0, 30), false, List.of(), false));
        replay.add(new CommitRecord(2, null, entries.subList(30, 40), true, List.of(
                new SitemapReport(ORIGIN + "/s.xml", 0, SitemapReport.Outcome.READ, 200, 40, null)), false));
        replay.add(new CommitRecord(3, new int[]{0, 16}, List.of(), null, List.of(), false));
        assertEquals(3, replay.commit());
        assertEquals(16, replay.batchEnd());
        assertTrue(replay.seeded());
        assertFalse(replay.ended());
        assertEquals(20, replay.lastEntryIndex());
        assertTrue(replay.takeReported(ORIGIN + "/s.xml"));
        assertFalse(replay.takeReported(ORIGIN + "/s.xml"), "a report is taken once");
        Frontier frontier = replay.frontier();
        assertEquals(40, frontier.size());
        assertEquals(entries.get(16), frontier.get(16));
        assertThrows(IllegalStateException.class, () -> frontier.get(15), "the committed entries are forgotten");
        assertEquals(Frontier.Fate.SEEN, frontier.offer(entries.get(3)));
    }

    @Test
    void recordsOutOfOrderDoNotReplay() {
        CrawlReplay gap = new CrawlReplay(new Frontier(100), null);
        assertThrows(IllegalStateException.class, () -> gap.add(new CommitRecord(2, null, List.of(), true, List.of(),
                false)), "a commit missing");
        CrawlReplay early = new CrawlReplay(new Frontier(100), null);
        early.add(new CommitRecord(1, null, List.of(entry("/a")), false, List.of(), false));
        assertThrows(IllegalStateException.class, () -> early.add(new CommitRecord(2, new int[]{0, 1}, List.of(),
                null, List.of(), false)), "a batch before the seeding ended");
        CrawlReplay twice = new CrawlReplay(new Frontier(100), null);
        assertThrows(IllegalStateException.class, () -> twice.add(new CommitRecord(1, null, List.of(entry("/a"),
                entry("/a")), true, List.of(), false)), "an entry appended twice");
        CrawlReplay skipped = new CrawlReplay(new Frontier(100), null);
        skipped.add(new CommitRecord(1, null, List.of(entry("/a"), entry("/b")), true, List.of(), false));
        assertThrows(IllegalStateException.class, () -> skipped.add(new CommitRecord(2, new int[]{1, 2}, List.of(),
                null, List.of(), true)), "a batch that does not start where the last ended");
    }

    @Test
    void anOverrideAllowsOnlyItsPrefixAndBypassesOnlyAtTheRoot() throws IOException {
        RobotsRules rules = new RobotsRules(List.of(ORIGIN + "/data/"));
        rules.add(ORIGIN, robots("User-agent: *\nDisallow: /data/\nDisallow: /private/\n"));
        assertEquals(RobotsRules.Verdict.ALLOWED, rules.check(ORIGIN + "/a"));
        assertEquals(RobotsRules.Verdict.OVERRIDDEN, rules.check(ORIGIN + "/data/x"));
        assertEquals(RobotsRules.Verdict.DISALLOWED, rules.check(ORIGIN + "/private/x"));
        assertEquals(RobotsRules.Verdict.DISALLOWED, rules.check("https://other.site.test/a"), "no file read");
        assertFalse(rules.bypasses(ORIGIN));
        RobotsRules root = new RobotsRules(List.of(ORIGIN + "/"));
        root.add(ORIGIN, RobotsTxt.unreachable());
        assertTrue(root.bypasses(ORIGIN));
        assertEquals(RobotsRules.Verdict.OVERRIDDEN, root.check(ORIGIN + "/a"));
    }

    @Test
    void theOperatorListsTheHostsAnOverrideMayBeFor() {
        List<String> listed = List.of("www.site.test", "*.example.no");
        assertTrue(RobotsRules.permitted("WWW.site.test", listed));
        assertTrue(RobotsRules.permitted("data.example.no", listed));
        assertTrue(RobotsRules.permitted("a.b.example.no", listed));
        assertFalse(RobotsRules.permitted("example.no", listed), "a wildcard is for subdomains only");
        assertFalse(RobotsRules.permitted("badexample.no", listed));
        assertFalse(RobotsRules.permitted("other.site.test", listed));
        assertFalse(RobotsRules.permitted("www.site.test", List.of()));
    }

    @Test
    void theSeedingReadsTheSitemapsInOrderAndStopsWhenFIsFull() throws IOException {
        Scope scope = new Scope(List.of(new Scope.Line(ORIGIN + "/", List.of(ORIGIN + "/skip/"))));
        RobotsRules rules = new RobotsRules(List.of());
        rules.add(ORIGIN, robots("User-agent: *\nDisallow: /hidden\nSitemap: " + ORIGIN + "/index.xml\n"));
        Map<String, String> site = Map.of(
                ORIGIN + "/index.xml", """
                        <sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
                          <sitemap><loc>https://www.site.test/one.xml</loc></sitemap>
                          <sitemap><loc>https://www.site.test/hidden.xml</loc></sitemap>
                          <sitemap><loc>https://other.site.test/elsewhere.xml</loc></sitemap>
                          <sitemap><loc>https://www.site.test/one.xml</loc></sitemap>
                        </sitemapindex>""",
                ORIGIN + "/one.xml", """
                        <urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
                          <url><loc>https://www.site.test/a</loc><lastmod>2026-12-01</lastmod></url>
                          <url><loc>https://www.site.test/skip/b</loc></url>
                          <url><loc>https://www.site.test/hidden/c</loc></url>
                          <url><loc>https://other.site.test/d</loc></url>
                          <url><loc>https://www.site.test/a</loc></url>
                          <url><loc>https://www.site.test/e</loc></url>
                          <url><loc>https://www.site.test/f</loc></url>
                        </urlset>""");
        Frontier frontier = new Frontier(2);
        List<String> reports = new ArrayList<>();
        SitemapSeed.Sink sink = new SitemapSeed.Sink() {
            @Override
            public Frontier.Fate append(CrawlEntry entry) {
                return frontier.offer(entry);
            }

            @Override
            public boolean full() {
                return frontier.isFull();
            }

            @Override
            public void reported(SitemapReport report) {
                reports.add(report.url().substring(ORIGIN.length()) + " " + report.outcome().label() + " "
                        + report.entries());
            }
        };
        new SitemapSeed(scope, rules, url -> new SitemapSeed.Answer(200, null, new ByteArrayInputStream(
                site.get(url).getBytes(StandardCharsets.UTF_8))), sink).seed(List.of(SitemapSeed.Source.ROBOTS,
                SitemapSeed.Source.of(ORIGIN + "/never.xml")));
        // the index first, then its first sitemap, cut when F is full after six of its entries were given
        assertEquals(List.of("/index.xml " + SitemapReport.Outcome.READ.label() + " 4",
                "/one.xml " + SitemapReport.Outcome.CUT.label() + " 6"), reports);
        assertEquals(2, frontier.size());
        assertEquals(ORIGIN + "/a", frontier.get(0).url());
        assertEquals("2026-12-01", frontier.get(0).lastmod());
        assertEquals(ORIGIN + "/e", frontier.get(1).url());
    }
}
