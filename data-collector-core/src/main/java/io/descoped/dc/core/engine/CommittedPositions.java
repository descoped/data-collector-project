package io.descoped.dc.core.engine;

import io.descoped.dc.api.content.ContentStore;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What an earlier run of a worker's topic left: where a feed resumes, and the positions it committed, so that a
 * resumed run never writes them again (#71).
 * <p>
 * When the worker starts, it reads two marks from the content store: the page topic's last position, the
 * {@link PageMark} of the last complete page, and the topic's last position, the last committed entry.
 * <ul>
 * <li>A feed resumes from the page mark when the mark is its own: the same feed, with the same values
 * ({@link #resume(String, String)}). It starts from the next page, or from the page itself when the feed ended
 * there; the page itself is then committed.</li>
 * <li>The entries of a committed page are committed up to and including the last committed entry, in the page's
 * order, when that entry is in the page: entries after it are new, as when the source's last page has grown since.
 * When that entry is not in the page, every entry of the page is committed.</li>
 * <li>In the first page of the run that has not met the entry mark, the entries up to and including the last committed
 * entry, in the page's order, are committed. If that entry is not in the page, none is.</li>
 * </ul>
 * The rules rest on the order of the stream: the mark of a page is kept before any entry of a later page is
 * published (the engine's feed and writer), so a stop or a crash leaves the last committed entry in the page at the
 * last page mark or in the page after it, which is the first page a resumed feed reads. The pages are not searched
 * further for the entry mark: a source that changed would never meet it, and nothing would be written.
 * <p>
 * Once a page has met the entry mark, it is not used again, so a source that repeats a position later is not
 * affected. A committed position that buffers no content is never taken, and a repeat of it later in the same run is
 * then not written either. Positions are compared by equality and page order only: they need not be sortable. One
 * worker uses an instance; its pages are fetched in order.
 */
public final class CommittedPositions {

    private final AtomicReference<PageMark> lastPage = new AtomicReference<>();
    // the page topic's last position as it is: a crawl reads its own mark from it
    private volatile String lastPagePosition;
    private volatile String lastEntry;
    private final AtomicBoolean firstOtherPageSeen = new AtomicBoolean();
    // the committed positions of the pages seen, each taken once by the entry that would publish it
    private final Set<String> committed = ConcurrentHashMap.newKeySet();

    /**
     * Creates marks with nothing committed; {@link #read(ContentStore, String)} reads them.
     */
    public CommittedPositions() {
        // nothing committed until read
    }

    // marks given directly, for tests
    CommittedPositions(PageMark lastPage, String lastEntry) {
        this.lastPage.set(lastPage);
        this.lastEntry = lastEntry;
    }

    /**
     * Reads the marks of a topic: the last position of its page topic and of the topic itself. A last position of the
     * page topic that is not a page mark resumes no feed.
     *
     * @param contentStore the content store
     * @param topic        the topic, or {@code null} if the worker publishes to none
     */
    public void read(ContentStore contentStore, String topic) {
        if (topic == null || contentStore == null || contentStore.isClosed()) {
            return;
        }
        lastPagePosition = contentStore.lastPosition(topic + "-pages");
        lastPage.set(PageMark.parse(lastPagePosition));
        lastEntry = contentStore.lastPosition(topic);
        firstOtherPageSeen.set(false);
        committed.clear();
    }

    /**
     * Where a feed resumes: the mark of the last complete page, when that page is the feed's, with the same values.
     *
     * @param feed   the id of the feed
     * @param values the hash of the values its request reads besides its paging value ({@link PageMark#hash})
     * @return the mark, or {@code null} when the feed starts from its start
     */
    public PageMark resume(String feed, String values) {
        PageMark page = lastPage.get();
        return page != null && page.feed().equals(feed) && page.values().equals(values) ? page : null;
    }

    /**
     * The last position of the page topic, as the worker read it: a crawl resumes from it when it is its own mark.
     *
     * @return the position, or {@code null} when the page topic has none
     */
    public String lastPagePosition() {
        return lastPagePosition;
    }

    /**
     * The last position of the topic, the last committed entry, as the worker read it.
     *
     * @return the position, or {@code null} when the topic has none
     */
    public String lastEntry() {
        return lastEntry;
    }

    /**
     * The committed positions among a page's entries.
     *
     * @param committedPage     whether the page is the last complete page of an earlier run, which a feed resumed at
     * @param expectedPositions the page's entry positions, in the page's order
     * @return the committed positions, empty if none
     */
    public Set<String> committedInPage(boolean committedPage, List<String> expectedPositions) {
        Set<String> inPage;
        String entry = lastEntry;
        int index = entry == null ? -1 : expectedPositions.indexOf(entry);
        if (committedPage) {
            if (index < 0) {
                // the last committed entry is in the next page
                inPage = new LinkedHashSet<>(expectedPositions);
            } else {
                // the page may have grown: what follows the last committed entry is new
                inPage = new LinkedHashSet<>(expectedPositions.subList(0, index + 1));
                firstOtherPageSeen.set(true);
            }
        } else if (!firstOtherPageSeen.compareAndSet(false, true)) {
            inPage = Set.of();
        } else {
            inPage = index < 0 ? Set.of() : new LinkedHashSet<>(expectedPositions.subList(0, index + 1));
        }
        committed.addAll(inPage);
        return inPage;
    }

    /**
     * Takes a position that a page found committed: true once for it, so that it is completed without being written.
     *
     * @param position the position
     * @return true if it is committed
     */
    public boolean take(String position) {
        return committed.remove(position);
    }
}
