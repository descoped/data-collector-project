package io.descoped.dc.core.crawl;

import java.util.HashMap;
import java.util.Map;

/**
 * The commit records of a crawl's page topic, replayed one at a time in the order of the topic, into what a resumed
 * run starts from: the frontier F with every entry appended and every position seen (the final URLs of the entries
 * that were redirected among them), the last commit and where the
 * next batch starts, how many entries in a row that failed the last batch ends with, whether the seeding has ended, the
 * sitemaps it reported, and whether the crawl has ended.
 * <p>
 * The records must follow each other: commits numbered from 1 without a gap, the seeding's records before the
 * batches', each batch starting where the one before ended, and every entry appended anew. A page topic whose records
 * do not fails the run ({@link IllegalStateException}), with a message that holds no URL.
 */
public final class CrawlReplay {

    private final Frontier frontier;
    private final String lastEntry;
    // how many times the seeding reported each sitemap
    private final Map<String, Integer> reported = new HashMap<>();
    private long commit;
    private int batchEnd;
    private int failing;
    private boolean seeded;
    private boolean ended;
    private int lastEntryIndex = -1;
    private String started;

    /**
     * A replay into an empty frontier.
     *
     * @param frontier  the frontier, empty, with the crawl's most entries
     * @param lastEntry the topic's last position, or {@code null} when the topic has none
     */
    public CrawlReplay(Frontier frontier, String lastEntry) {
        if (frontier.size() != 0) {
            throw new IllegalArgumentException("A replay starts from an empty frontier");
        }
        this.frontier = frontier;
        this.lastEntry = lastEntry;
    }

    /**
     * Replays the next record.
     *
     * @param next the record
     * @throws IllegalStateException when it does not follow the records before it
     */
    public void add(CommitRecord next) {
        if (ended) {
            throw notReplayed("a record follows the record that ended the crawl");
        }
        if (next.commit() != commit + 1) {
            throw notReplayed("the commits are not numbered in order");
        }
        if (next.isSeeding() == seeded) {
            throw notReplayed(seeded ? "a record of the seeding follows its end" : "a batch comes before the"
                    + " seeding has ended");
        }
        appended(next);
        seen(next);
        next.sitemaps().forEach(report -> reported.merge(report.url(), 1, Integer::sum));
        if (next.isSeeding()) {
            seeded = next.seeded();
        } else {
            batch(next);
        }
        if (next.commit() == 1) {
            started = next.started();
        }
        failing = next.failing();
        ended = next.ended();
        commit = next.commit();
    }

    private void appended(CommitRecord next) {
        for (CrawlEntry entry : next.appended()) {
            if (frontier.offer(entry) != Frontier.Fate.APPENDED) {
                throw notReplayed("an entry is appended twice, or past the most entries");
            }
            if (entry.position().equals(lastEntry)) {
                lastEntryIndex = frontier.size() - 1;
            }
        }
    }

    private void seen(CommitRecord next) {
        for (String position : next.seen()) {
            try {
                frontier.seePosition(position);
            } catch (IllegalArgumentException _) {
                throw notReplayed("a position seen is not one of a crawl");
            }
        }
    }

    private void batch(CommitRecord next) {
        int[] batch = next.batch();
        if (batch[0] != batchEnd || batch[1] <= batch[0] || batch[1] > frontier.size()) {
            throw notReplayed("a batch does not start where the batch before it ended");
        }
        batchEnd = batch[1];
    }

    /**
     * The frontier, with the entries before the next batch forgotten.
     *
     * @return the frontier
     */
    public Frontier frontier() {
        frontier.forget(batchEnd);
        return frontier;
    }

    /**
     * The number of the last commit replayed.
     *
     * @return the commit, 0 when none was
     */
    public long commit() {
        return commit;
    }

    /**
     * Where the next batch starts: where the last batch committed ended.
     *
     * @return the index in F
     */
    public int batchEnd() {
        return batchEnd;
    }

    /**
     * How many entries in a row that failed, in F's order, the last batch committed ends with: where a resumed run
     * goes on counting them.
     *
     * @return the entries, 0 when no batch committed or the last ends with one that did not fail
     */
    public int failing() {
        return failing;
    }

    /**
     * When the crawl started, as its first record keeps it.
     *
     * @return the time, or {@code null} when no record keeps one
     */
    public String started() {
        return started;
    }

    /**
     * Whether the seeding has ended.
     *
     * @return {@code true} when a record said so
     */
    public boolean seeded() {
        return seeded;
    }

    /**
     * Whether the crawl has ended: its last record said so.
     *
     * @return {@code true} when it did
     */
    public boolean ended() {
        return ended;
    }

    /**
     * Takes a report of a sitemap that a resumed seeding makes again: true as many times as the records reported it,
     * so that a resumed seeding writes each report once, where the run it resumes would have.
     *
     * @param url the canonical URL of the sitemap
     * @return {@code true} when a record reported it, and the report is taken
     */
    public boolean takeReported(String url) {
        Integer count = reported.get(url);
        if (count == null) {
            return false;
        }
        if (count == 1) {
            reported.remove(url);
        } else {
            reported.put(url, count - 1);
        }
        return true;
    }

    /**
     * Where the topic's last position is in F.
     *
     * @return its index in F, or -1 when the topic has none or no entry of F has it
     */
    public int lastEntryIndex() {
        return lastEntryIndex;
    }

    private static IllegalStateException notReplayed(String why) {
        return new IllegalStateException("The page topic's commit records of the crawl do not replay: " + why);
    }
}
