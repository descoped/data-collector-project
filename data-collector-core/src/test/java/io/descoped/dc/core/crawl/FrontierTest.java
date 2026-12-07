package io.descoped.dc.core.crawl;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frontier: what it appends, what it has seen, its most entries, and the cut rule of its batches, which gives the
 * same batches whatever the timing of the commits.
 */
class FrontierTest {

    private static CrawlEntry entry(String path) {
        return new CrawlEntry("https://www.site.test" + path, CrawlEntry.Found.SITEMAP, 0, null, false);
    }

    @Test
    void anEntryIsAppendedOnceAndNotPastTheMost() {
        Frontier frontier = new Frontier(3);
        assertEquals(Frontier.Fate.APPENDED, frontier.offer(entry("/a")));
        assertEquals(Frontier.Fate.SEEN, frontier.offer(entry("/a")));
        assertEquals(Frontier.Fate.APPENDED, frontier.offer(entry("/b")));
        assertEquals(Frontier.Fate.APPENDED, frontier.offer(entry("/d")));
        assertTrue(frontier.isFull());
        assertEquals(Frontier.Fate.FULL, frontier.offer(entry("/e")));
        assertEquals(Frontier.Fate.SEEN, frontier.offer(entry("/b")), "seen comes before full");
        assertEquals(3, frontier.size());
    }

    // a link is seen at once and appended at the commit; F and the links that wait are bound by the most entries; a
    // URL seen without an entry (a redirect's final URL) is never appended
    @Test
    void aLinkWaitsForTheCommitAndASeenUrlIsNeverAppended() {
        Frontier frontier = new Frontier(4);
        frontier.offer(entry("/"));
        assertTrue(frontier.see("https://www.site.test/moved-to"));
        assertFalse(frontier.see("https://www.site.test/moved-to"), "seen once");
        assertEquals(Frontier.Fate.APPENDED, frontier.link(link("/a")));
        assertEquals(Frontier.Fate.SEEN, frontier.link(link("/a")), "seen while it waits");
        assertEquals(Frontier.Fate.SEEN, frontier.link(link("/moved-to")));
        assertEquals(Frontier.Fate.SEEN, frontier.link(link("/")));
        assertEquals(Frontier.Fate.APPENDED, frontier.link(link("/b")));
        assertEquals(1, frontier.size(), "nothing is appended before the commit");
        assertEquals(Frontier.Fate.APPENDED, frontier.link(link("/c")));
        assertEquals(Frontier.Fate.FULL, frontier.link(link("/d")), "F and the links that wait hold the most");
        assertEquals(List.of("https://www.site.test/a", "https://www.site.test/b", "https://www.site.test/c"),
                frontier.appendLinks().stream().map(CrawlEntry::url).toList());
        assertEquals(4, frontier.size());
        assertEquals(List.of(), frontier.appendLinks());
        assertTrue(frontier.hasSeen("https://www.site.test/c"));
        assertFalse(frontier.hasSeen("https://www.site.test/d"), "a link cut is not seen");
        Frontier replayed = new Frontier(4);
        replayed.seePosition(CrawlEntry.position("https://www.site.test/moved-to"));
        assertTrue(replayed.hasSeen("https://www.site.test/moved-to"));
        assertThrows(IllegalArgumentException.class, () -> replayed.seePosition("abc"));
    }

    private static CrawlEntry link(String path) {
        return new CrawlEntry("https://www.site.test" + path, CrawlEntry.Found.LINK, 1, null, false,
                CrawlEntry.position("https://www.site.test/"));
    }

    @Test
    void aFetchedEntryIsForgottenAndStaysSeen() {
        Frontier frontier = new Frontier(10);
        frontier.offer(entry("/a"));
        frontier.offer(entry("/b"));
        frontier.forget(1);
        assertThrows(IllegalStateException.class, () -> frontier.get(0));
        assertEquals("https://www.site.test/b", frontier.get(1).url());
        assertEquals(Frontier.Fate.SEEN, frontier.offer(entry("/a")));
    }

    @Test
    void thePositionIsTheFirst128BitsOfTheSha256() {
        String position = CrawlEntry.position("https://www.site.test/");
        assertEquals(32, position.length());
        assertTrue(position.matches("[0-9a-f]{32}"));
        assertEquals(position, entry("/").position());
        long[] bits = CrawlEntry.bits("https://www.site.test/");
        assertEquals(position, "%016x%016x".formatted(bits[0], bits[1]));
    }

    @Test
    void theSeenSetHoldsManyPositions() {
        Frontier frontier = new Frontier(20_000);
        for (int i = 0; i < 20_000; i++) {
            assertEquals(Frontier.Fate.APPENDED, frontier.offer(entry("/" + i)));
        }
        for (int i = 0; i < 20_000; i++) {
            assertEquals(Frontier.Fate.SEEN, frontier.offer(entry("/" + i)));
        }
    }

    @Test
    void theCutRule() {
        assertEquals(16, Frontier.cut(0, 40, false), "a whole batch is cut before the commit before it");
        assertEquals(-1, Frontier.cut(32, 40, false), "a part of a batch waits for the commit before it");
        assertEquals(40, Frontier.cut(32, 40, true), "and is cut once it has come");
        assertEquals(-1, Frontier.cut(40, 40, true), "F is exhausted");
    }

    // the batches of a crawl whose commits append entries (C7's links), under a random order of cuts and commits:
    // every order gives the same batches, which cover F as it ends
    @Test
    void theBatchesAreTheSameWhateverTheTimingOfTheCommits() {
        List<List<String>> runs = new ArrayList<>();
        for (int seed = 0; seed < 300; seed++) {
            runs.add(batches(new Random(seed)));
        }
        List<String> first = runs.getFirst();
        runs.forEach(run -> assertEquals(first, run));
        assertEquals("[0, 16]", first.getFirst());
    }

    // F after the seeding has 37 entries; the commit of batch k appends appended(k) more
    private static int appended(int batch) {
        return batch < 0 ? 37 : batch < 8 ? batch * 7 % 20 : 0;
    }

    private static List<String> batches(Random random) {
        int size = appended(-1);
        List<String> cut = new ArrayList<>();
        int committed = 0;
        int start = 0;
        while (true) {
            boolean canCommit = committed < cut.size();
            int end = Frontier.cut(start, size, committed == cut.size());
            if (!canCommit && end < 0) {
                break;
            }
            if (end >= 0 && (!canCommit || random.nextBoolean())) {
                cut.add("[" + start + ", " + end + "]");
                start = end;
            } else {
                size += appended(committed++);
            }
        }
        assertEquals(size, start, "the batches cover F");
        return cut;
    }
}
