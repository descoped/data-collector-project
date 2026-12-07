package io.descoped.dc.core.crawl;

import java.util.ArrayList;
import java.util.List;

/**
 * The frontier of a crawl, F: the list of its entries, in the order they were appended, which only grows, and the
 * positions it has seen. An entry is appended once the crawl's filters (its canonical form, the scope, robots) have
 * passed it, and then only when its position is not seen and F holds fewer than the most entries, N: then F is full,
 * and an entry offered after is dropped.
 * <p>
 * F is cut into batches of {@value #BATCH} entries ({@link #cut}). Batch k covers F[s, e) from where batch k-1 ended,
 * and ends at {@code min(s + B, |F|)} as F is when batch k-1 has committed; it is cut as soon as F holds {@code s + B}
 * entries or batch k-1 has committed. F grows only at commits, and commits come in batch order, so the batches are the
 * same whatever the timing: F, its batches and the stream are a function of the text and the site alone.
 * <p>
 * Once an entry is fetched it is forgotten ({@link #forget}): F keeps the URLs of the entries not yet fetched, and the
 * positions of all. Not thread-safe: one thread of a run owns it.
 */
public final class Frontier {

    /**
     * The entries of a batch: a constant of {@code crawl 1}, so that a crawl's page topic does not depend on the
     * configuration.
     */
    public static final int BATCH = 16;

    /**
     * What became of an entry offered to F.
     */
    public enum Fate {
        /**
         * It is appended.
         */
        APPENDED,
        /**
         * Its position is seen: an entry before it, or a redirect's target, has it.
         */
        SEEN,
        /**
         * F holds the most entries: it is dropped.
         */
        FULL
    }

    private final long most;
    private final List<CrawlEntry> entries = new ArrayList<>();
    private final Seen seen = new Seen();
    private int forgotten;

    /**
     * An empty frontier.
     *
     * @param most the most entries, N, at least 1
     * @throws IllegalArgumentException if it is below 1
     */
    public Frontier(long most) {
        if (most < 1) {
            throw new IllegalArgumentException("A frontier holds at least one entry");
        }
        this.most = most;
    }

    /**
     * Offers an entry that passed the crawl's filters.
     *
     * @param entry the entry
     * @return what became of it
     */
    public Fate offer(CrawlEntry entry) {
        long[] bits = CrawlEntry.bits(entry.url());
        if (seen.contains(bits)) {
            return Fate.SEEN;
        }
        if (isFull()) {
            return Fate.FULL;
        }
        seen.add(bits);
        entries.add(entry);
        return Fate.APPENDED;
    }

    /**
     * Marks a URL seen without appending it: the target of a redirect, which a later entry need not fetch again.
     *
     * @param canonical the canonical URL
     * @return {@code true} when it was not seen
     */
    public boolean see(String canonical) {
        return seen.add(CrawlEntry.bits(canonical));
    }

    /**
     * Whether a position is of an entry F has seen.
     *
     * @param position 32 hex digits
     * @return {@code true} when it is
     */
    public boolean hasSeen(String position) {
        return seen.contains(CrawlEntry.bitsOf(position));
    }

    /**
     * Whether F holds the most entries.
     *
     * @return {@code true} when it does
     */
    public boolean isFull() {
        return entries.size() >= most;
    }

    /**
     * The most entries.
     *
     * @return N
     */
    public long most() {
        return most;
    }

    /**
     * How many entries F holds, the forgotten ones too.
     *
     * @return |F|
     */
    public int size() {
        return entries.size();
    }

    /**
     * An entry of F.
     *
     * @param index its index
     * @return the entry
     * @throws IllegalStateException when it is forgotten
     */
    public CrawlEntry get(int index) {
        CrawlEntry entry = entries.get(index);
        if (entry == null) {
            throw new IllegalStateException("The entry " + index + " of the frontier is fetched and forgotten");
        }
        return entry;
    }

    /**
     * Forgets the entries before an index: they are fetched. Their positions stay seen.
     *
     * @param below the index of the first entry kept
     */
    public void forget(int below) {
        for (int i = forgotten; i < below && i < entries.size(); i++) {
            entries.set(i, null);
        }
        forgotten = Math.max(forgotten, Math.min(below, entries.size()));
    }

    /**
     * Where a batch that starts at an index ends, if it can be cut now: as soon as F holds a whole batch after its
     * start, or once the batch before it has committed, when F has an entry after its start at all.
     *
     * @param start           where the batch starts: where the batch before it ended
     * @param size            |F| now
     * @param beforeCommitted whether the batch before it has committed (or there is none)
     * @return the index where it ends, or -1 when it cannot be cut now (or, once the batch before has committed, when F
     *         has no entry after its start: the crawl has ended)
     */
    public static int cut(int start, int size, boolean beforeCommitted) {
        if (size >= start + BATCH) {
            return start + BATCH;
        }
        return beforeCommitted && size > start ? size : -1;
    }
}
