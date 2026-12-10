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
    void aMarkIsReadBackAndAFeedsMarkIsNoCrawls() {
        CrawlMark mark = new CrawlMark("site", "0123456789abcdef", 3);
        assertEquals("{\"crawl\":\"site\",\"fingerprint\":\"0123456789abcdef\",\"commit\":3}",
                mark.fields().toString());
        assertEquals(mark, CrawlMark.of(mark.fields()));
        assertEquals(mark, CrawlMark.of(mark.fields().toString().getBytes(StandardCharsets.UTF_8)));
        assertNull(CrawlMark.of("{\"function\":\"f\",\"page\":1}".getBytes(StandardCharsets.UTF_8)));
        assertNull(CrawlMark.of("12".getBytes(StandardCharsets.UTF_8)));
        assertNull(CrawlMark.of("{".getBytes(StandardCharsets.UTF_8)));
        assertNull(CrawlMark.of((byte[]) null));
        assertThrows(IllegalArgumentException.class, () -> new CrawlMark("site", "f", 0));
    }

    @Test
    void aCommitRecordIsReadBack() {
        CommitRecord seeding = new CommitRecord(1, null, List.of(
                new CrawlEntry(ORIGIN + "/", CrawlEntry.Found.START, 0, null, false),
                new CrawlEntry(ORIGIN + "/a", CrawlEntry.Found.SITEMAP, 0, "2026-12-01", true)), List.of(), 0, true,
                List.of(new SitemapReport(ORIGIN + "/sitemap.xml", 0, SitemapReport.Outcome.READ, 200, 1, null),
                        new SitemapReport(ORIGIN + "/gone.xml", 1, SitemapReport.Outcome.GONE, 410, null, null)),
                false);
        assertEquals(seeding, CommitRecord.parse(seeding.json()));
        assertTrue(seeding.isSeeding());
        CommitRecord batch = new CommitRecord(2, new int[]{0, 2}, List.of(), List.of(), 0, null, List.of(), true);
        assertEquals(batch, CommitRecord.parse(batch.json()));
        assertEquals("{\"rule\":" + CanonicalUrl.RULE + ",\"commit\":2,\"batch\":[0,2],\"appended\":[],\"ended\":true}",
                new String(batch.json(), StandardCharsets.UTF_8));
        CommitRecord links = new CommitRecord(3, new int[]{2, 4}, List.of(new CrawlEntry(ORIGIN + "/b",
                CrawlEntry.Found.LINK, 1, null, false, CrawlEntry.position(ORIGIN + "/"))),
                List.of(CrawlEntry.position(ORIGIN + "/moved-to")), 0, null, List.of(), false);
        assertEquals(links, CommitRecord.parse(links.json()));
        assertEquals("{\"rule\":" + CanonicalUrl.RULE + ",\"commit\":3,\"batch\":[2,4],\"appended\":[{\"url\":\""
                + ORIGIN + "/b\",\"found\":\"link\",\"depth\":1,\"from\":\"" + CrawlEntry.position(ORIGIN + "/")
                + "\"}],\"seen\":[\"" + CrawlEntry.position(ORIGIN + "/moved-to") + "\"],\"ended\":false}",
                new String(links.json(), StandardCharsets.UTF_8));
        CommitRecord failing = new CommitRecord(4, new int[]{4, 6}, List.of(), List.of(), 2, null, List.of(), false);
        assertEquals(failing, CommitRecord.parse(failing.json()));
        assertEquals("{\"rule\":" + CanonicalUrl.RULE + ",\"commit\":4,\"batch\":[4,6],\"appended\":[],\"failing\":2,"
                + "\"ended\":false}", new String(failing.json(), StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> new CommitRecord(1, null, List.of(), List.of(), 1, true,
                List.of(), false), "the seeding fetches no entry");
        byte[] belowZero = ("{\"rule\":1,\"commit\":2,\"batch\":[0,1],\"appended\":[],\"failing\":-1,"
                + "\"ended\":false}").getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> CommitRecord.parse(belowZero), "a count below 0");
        byte[] fromNowhere = ("{\"rule\":1,\"commit\":1,\"batch\":[0,1],\"appended\":[{\"url\":\"" + ORIGIN
                + "/b\",\"found\":\"link\",\"depth\":1}],\"ended\":false}").getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> CommitRecord.parse(fromNowhere),
                "a link without the page it is from");
        byte[] noRule = "{\"commit\":1}".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> CommitRecord.parse(noRule),
                "a record of another rule, or none");
        byte[] notJson = "not json".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> CommitRecord.parse(notJson));
    }

    @Test
    void theRecordsReplayF() {
        List<CrawlEntry> entries = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            entries.add(entry("/" + i));
        }
        CrawlReplay replay = new CrawlReplay(new Frontier(100), entries.get(20).position());
        replay.add(new CommitRecord(1, null, entries.subList(0, 30), List.of(), 0, false, List.of(), false));
        replay.add(new CommitRecord(2, null, entries.subList(30, 40), List.of(), 0, true, List.of(
                new SitemapReport(ORIGIN + "/s.xml", 0, SitemapReport.Outcome.READ, 200, 40, null)), false));
        replay.add(new CommitRecord(3, new int[]{0, 16}, List.of(), List.of(), 3, null, List.of(), false));
        assertEquals(3, replay.commit());
        assertEquals(16, replay.batchEnd());
        assertEquals(3, replay.failing(), "a resumed run goes on counting the entries that failed");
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

    // a batch's record replays its links into F and its positions seen into the seen-set, so a resumed crawl does
    // not append a link again nor fetch a redirect's final URL
    @Test
    void theLinksAndThePositionsSeenReplay() {
        CrawlReplay replay = new CrawlReplay(new Frontier(100), null);
        replay.add(new CommitRecord(1, null, List.of(entry("/")), List.of(), 0, true, List.of(), false));
        CrawlEntry link = new CrawlEntry(ORIGIN + "/a", CrawlEntry.Found.LINK, 1, null, false,
                CrawlEntry.position(ORIGIN + "/"));
        replay.add(new CommitRecord(2, new int[]{0, 1}, List.of(link), List.of(CrawlEntry.position(
                ORIGIN + "/landing")), 0, null, List.of(), false));
        Frontier frontier = replay.frontier();
        assertEquals(2, frontier.size());
        assertEquals(link, frontier.get(1));
        assertTrue(frontier.hasSeen(ORIGIN + "/landing"));
        assertEquals(Frontier.Fate.SEEN, frontier.link(new CrawlEntry(ORIGIN + "/landing", CrawlEntry.Found.LINK, 2,
                null, false, link.position())));
        CrawlReplay broken = new CrawlReplay(new Frontier(100), null);
        broken.add(new CommitRecord(1, null, List.of(entry("/")), List.of(), 0, true, List.of(), false));
        CommitRecord notAPosition = new CommitRecord(2, new int[]{0, 1}, List.of(), List.of("not a position"), 0,
                null, List.of(), false);
        assertThrows(IllegalStateException.class, () -> broken.add(notAPosition));
    }

    @Test
    void anEntrysRecordListsItsLinksAndTheOverrideOfItsDirectives() {
        CrawlEntry entry = new CrawlEntry(ORIGIN + "/b", CrawlEntry.Found.LINK, 1, null, false,
                CrawlEntry.position(ORIGIN + "/"));
        Links.Listing listing = new Links.Listing();
        listing.add(ORIGIN + "/c", Links.Fate.FOLLOWED);
        listing.add(null, Links.Fate.NOT_A_URL);
        CrawlRecord crawlRecord = new CrawlRecord(entry, CrawlRecord.Outcome.NOINDEX, 200, "html", null, true,
                listing.links(), null, null);
        assertEquals("{\"rule\":1,\"url\":\"" + ORIGIN + "/b\",\"found\":\"link\",\"depth\":1,\"from\":\""
                + CrawlEntry.position(ORIGIN + "/") + "\",\"outcome\":\"noindex\",\"status\":200,\"kind\":\"html\","
                + "\"robots\":\"overridden\",\"links\":{\"total\":2,\"listed\":[{\"url\":\"" + ORIGIN
                + "/c\",\"fate\":\"followed\"},{\"fate\":\"not-a-url\"}]}}",
                new String(crawlRecord.json(), StandardCharsets.UTF_8));
        Links.Listing many = new Links.Listing();
        for (int i = 0; i < Links.MOST_LISTED + 5; i++) {
            many.add(ORIGIN + "/" + i, Links.Fate.CUT);
        }
        assertEquals(Links.MOST_LISTED + 5, many.links().total());
        assertEquals(Links.MOST_LISTED, many.links().listed().size());
    }

    @Test
    void recordsOutOfOrderDoNotReplay() {
        CrawlReplay gap = new CrawlReplay(new Frontier(100), null);
        CommitRecord second = new CommitRecord(2, null, List.of(), List.of(), 0, true, List.of(), false);
        assertThrows(IllegalStateException.class, () -> gap.add(second), "a commit missing");
        CrawlReplay early = new CrawlReplay(new Frontier(100), null);
        early.add(new CommitRecord(1, null, List.of(entry("/a")), List.of(), 0, false, List.of(), false));
        CommitRecord batch = new CommitRecord(2, new int[]{0, 1}, List.of(), List.of(), 0, null, List.of(), false);
        assertThrows(IllegalStateException.class, () -> early.add(batch), "a batch before the seeding ended");
        CrawlReplay twice = new CrawlReplay(new Frontier(100), null);
        CommitRecord doubled = new CommitRecord(1, null, List.of(entry("/a"), entry("/a")), List.of(), 0, true,
                List.of(), false);
        assertThrows(IllegalStateException.class, () -> twice.add(doubled), "an entry appended twice");
        CrawlReplay skipped = new CrawlReplay(new Frontier(100), null);
        skipped.add(new CommitRecord(1, null, List.of(entry("/a"), entry("/b")), List.of(), 0, true, List.of(),
                false));
        CommitRecord elsewhere = new CommitRecord(2, new int[]{1, 2}, List.of(), List.of(), 0, null, List.of(), true);
        assertThrows(IllegalStateException.class, () -> skipped.add(elsewhere),
                "a batch that does not start where the last ended");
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
