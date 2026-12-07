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
        assertTrue(frontier.see("https://www.site.test/c"), "a redirect's target is seen, not appended");
        assertEquals(Frontier.Fate.SEEN, frontier.offer(entry("/c")));
        assertEquals(Frontier.Fate.APPENDED, frontier.offer(entry("/d")));
        assertTrue(frontier.isFull());
        assertEquals(Frontier.Fate.FULL, frontier.offer(entry("/e")));
        assertEquals(Frontier.Fate.SEEN, frontier.offer(entry("/b")), "seen comes before full");
        assertEquals(3, frontier.size());
        assertTrue(frontier.hasSeen(CrawlEntry.position("https://www.site.test/c")));
        assertFalse(frontier.hasSeen(CrawlEntry.position("https://www.site.test/e")));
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
        assertEquals(bits[0], CrawlEntry.bitsOf(position)[0]);
        assertEquals(bits[1], CrawlEntry.bitsOf(position)[1]);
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
