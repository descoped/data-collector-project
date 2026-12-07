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
 * The links of a batch's pages are taken in F's order as its entries are released ({@link #link}): one not seen is
 * seen at once and waits, and the batch's commit appends the links that wait ({@link #appendLinks}), so F grows only
 * at commits. The final URL of an entry that was redirected is seen ({@link #see}) without being appended, so a link
 * to it is not fetched again.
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
         * Its position is seen: an entry before it has it.
         */
        SEEN,
        /**
         * F holds the most entries: it is dropped.
         */
        FULL
    }

    private final long most;
    private final List<CrawlEntry> entries = new ArrayList<>();
    private final List<CrawlEntry> links = new ArrayList<>();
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
     * Takes a link of a page whose batch has not committed: one not seen is seen, and waits for the commit, when F and
     * the links that wait are fewer than the most entries.
     *
     * @param entry the link, which passed the crawl's filters
     * @return {@link Fate#APPENDED} when it waits to be appended, {@link Fate#SEEN} or {@link Fate#FULL}
     */
    public Fate link(CrawlEntry entry) {
        long[] bits = CrawlEntry.bits(entry.url());
        if (seen.contains(bits)) {
            return Fate.SEEN;
        }
        if (entries.size() + links.size() >= most) {
            return Fate.FULL;
        }
        seen.add(bits);
        links.add(entry);
        return Fate.APPENDED;
    }

    /**
     * Appends the links that wait, in the order they were taken: the commit of their batch.
     *
     * @return the links appended
     */
    public List<CrawlEntry> appendLinks() {
        List<CrawlEntry> appended = List.copyOf(links);
        entries.addAll(links);
        links.clear();
        return appended;
    }

    /**
     * Sees a URL without appending it: the final URL of an entry that was redirected.
     *
     * @param canonical the canonical URL
     * @return {@code true} when it was not seen before
     */
    public boolean see(String canonical) {
        return seen.add(CrawlEntry.bits(canonical));
    }

    /**
     * Sees a position without appending it, as a commit record kept it.
     *
     * @param position the position, 32 hex digits
     * @throws IllegalArgumentException when it is not 32 hex digits
     */
    public void seePosition(String position) {
        seen.add(CrawlEntry.positionBits(position));
    }

    /**
     * Whether a URL is seen: an entry of F has its position, a link that waits has it, or it was seen.
     *
     * @param canonical the canonical URL
     * @return {@code true} when it is
     */
    public boolean hasSeen(String canonical) {
        return seen.contains(CrawlEntry.bits(canonical));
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
