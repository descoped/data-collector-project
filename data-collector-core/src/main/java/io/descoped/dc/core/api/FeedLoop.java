package io.descoped.dc.core.api;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.model.api.CarryStarted;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.Listing;
import io.descoped.dc.core.engine.MarkValues;
import io.descoped.dc.core.engine.Page;
import io.descoped.dc.core.engine.PageRecord;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.core.engine.RecordSlot;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TaskGroup;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.security.Masking;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One run of a feed: its pages, each on a thread of its own, read ahead, and completed in order on the thread that
 * runs the feed.
 * <p>
 * The feed is a listing ({@link Listing}), whose key is made from its call path: its first page is where its pass
 * goes on, or where a new pass starts after the pass before ended, or else the feed's start; a start that gives
 * nothing asks for no page. A new pass writes its {@code pass} record before its first page. The next page is asked
 * for once the last page's steps are done, the feed does not end at it and it did not end the stream, and the
 * read-ahead wants it: when a page's items are counted, and again whenever positions are released, while fewer
 * positions than the read-ahead are counted and not released, over all pages so far, and no page is asked for already.
 * A page completes when its items are done: it is then kept, as a {@code page} record of its key, when it has items
 * and the entry limit did not cut it, with the page beside it unless every entry of it was written before. The paging
 * ends at a complete page that ended the stream or that the feed ends at: its next value is {@code null}, or its stop
 * holds, or a page without items; the feed then writes its {@code end} record, unless the entry limit cut the page,
 * with the values its {@code carry} lines read on that page, and that page beside it when it had no items. A pass that
 * starts from carried values has a carried paging value as its first page, or else the feed's start; either way the
 * feed sees each carried parameter in its place, but one the task gives a value. When no page is asked for
 * once the last page completes (read-ahead 0, or a page without items), the next one is asked for then. A page that
 * failed fails the feed, in a {@link CompletionException}, when it is the oldest page not complete.
 * <p>
 * The record of a page is kept before any entry of a page after it is published: when the page after it is asked for
 * before the page is complete, the page's record has its slot in the stream before the entries of the page after it
 * ({@link StreamWriter#reserveRecord()}), and the slot is done when the page is complete, after its mark is kept, or once it
 * is known not to be kept. So a stop leaves the
 * topic's last position at most in the page after the last record, where a resumed run looks for it
 * ({@link TopicState}). The pages are still read ahead, and the entries of a page published as they are done:
 * only the page boundary waits, the entries of a page held until the page before it is complete.
 * <p>
 * The loop tells, in order, when the steps of the oldest page not complete are done, and when it is complete; each
 * page tells when it starts, and the positions it expects and those the writer released.
 */
public final class FeedLoop implements Page.Listener {

    // the fields of a page's record, as a dry run shows them
    private static final String FUNCTION = "function";
    private static final String VALUES = "values";
    private static final String PAGE = "page";
    private static final String NEXT = "next";

    private final Feed feed;
    private final Frame caller;
    private final Functions functions;
    private final StreamWriter writer;
    private final TopicState committed;
    private final EngineEvents events;
    private final int readAhead;
    private final Masking masking;
    private final Set<String> given;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayDeque<Page> pages = new ArrayDeque<>();
    // the feed's thread alone: the record slot of a page the page after it waits behind, by page
    private final Map<Page, RecordSlot> records = new IdentityHashMap<>();
    private Listing listing;
    private Page last;
    // the page the paging ended at: it ended the stream or the feed ends at it, and the limit did not cut it
    private Page ended;
    private boolean prefetch;
    private long expectedTotal;
    private long releasedTotal;
    private int pending = 1;

    // the paging value of the first page the pass in this run asked for, and whether the next page started is the
    // first of a pass from what an earlier pass left
    private Object firstAsked;
    private boolean restartable;
    // what the time a pass starts is read from
    private final Clock clock;

    FeedLoop(Feed feed, Frame caller, Functions functions, StreamWriter writer, TopicState committed,
             EngineEvents events, int readAhead, Masking masking, Set<String> given, Clock clock) {
        this.clock = clock;
        this.feed = feed;
        this.caller = caller;
        this.functions = functions;
        this.writer = writer;
        this.committed = committed;
        this.events = events;
        this.readAhead = readAhead;
        this.masking = masking;
        this.given = given;
    }

    /**
     * Runs the feed until its paging ends.
     *
     * @param variables the feed's variables
     * @throws InterruptedException when the thread is interrupted while it waits for a page
     */
    void run(Map<String, Object> variables) throws InterruptedException {
        String values = Listing.values(feed.parameters(), feed.headers(), variables, masking);
        listing = Listing.of(Listing.FEED, caller.path(), feed.id(), values, committed);
        if (feed.carry().stream().anyMatch(carry -> carry.value() instanceof CarryStarted)) {
            listing.starts(clock.instant());
        }
        if (overlaps()) {
            listing.overlaps(committed);
        }
        if (feed.restart() != null) {
            listing.keepsStart();
        }
        try {
            pass(variables, null);
        } catch (Restarted restarted) {
            // the pass's start was refused: no page started
            restart(variables, restarted.status());
        } catch (CompletionException e) {
            if (!(e.getCause() instanceof Restarted restarted)) {
                throw e;
            }
            // the refused page started and never completes: it is done for the observers, which count the pages
            // in flight
            events.pageComplete(feed.id());
            restart(variables, restarted.status());
        }
    }

    // the pass that replaces the one whose first request the source refused with a restart status: from the start of
    // the pass, or from the start of the feed without carried values when the refused request was the pass's first.
    // Its first request is not restartable: a second refusal fails the run
    private void restart(Map<String, Object> variables, int status) throws InterruptedException {
        Object passStart = listing.passStart();
        boolean fromPassStart = listing.from() == Listing.From.RESUMES && passStart != null
                && !passStart.equals(firstAsked);
        listing = listing.restart(status, committed, fromPassStart, clock.instant());
        // the pass's pages are gone: its group ended with the refused page, so no page thread reads them now, but each
        // field is the lock's, as every other write of it is
        lock.lock();
        try {
            pages.clear();
            records.clear();
            last = null;
            prefetch = false;
            pending = 1;
            ended = null;
        } finally {
            lock.unlock();
        }
        pass(variables, fromPassStart ? passStart : null);
    }

    // the paging value a pass starts at: the one given, else where the listing says: a carried one, none for a restart
    // (the start of the feed gives it), else the first page it holds
    private Object firstPage(Object restartAt, Map<String, Object> carried) {
        if (restartAt != null) {
            return restartAt;
        }
        return switch (listing.from()) {
            case CARRIED -> carried.get(feed.start().name());
            case RESTART -> null;
            default -> listing.firstPage();
        };
    }

    // a pass of the feed, from the paging value given, or as the listing starts
    private void pass(Map<String, Object> variables, Object restartAt) throws InterruptedException {
        Map<String, Object> carried = carried();
        Map<String, Object> feedVariables = new LinkedHashMap<>(variables);
        carried.forEach((name, value) -> {
            if (!name.equals(feed.start().name()) && !given.contains(name)) {
                feedVariables.put(name, value);
            }
        });
        Object first = firstPage(restartAt, carried);
        // the pass's first request may be refused with a restart status: its start's, when it asks for its first page
        boolean fromEarlierPass = feed.restart() != null && listing.fromEarlierPass()
                && listing.from() != Listing.From.RESTART;
        if (first == null) {
            first = functions.start(feed, feedVariables, caller, fromEarlierPass);
            fromEarlierPass = false;
        }
        if (first == null) {
            return;
        }
        if (listing.startsPass()) {
            writer.writeRecord(listing.pass(first));
        }
        firstAsked = first;
        restartable = fromEarlierPass;
        try (TaskGroup group = TaskGroup.independent()) {
            start(group, feedVariables, first);
            while (!step(group)) {
                // the next page, or the next change
            }
            group.join();
        }
        if (ended != null) {
            writer.writeRecord(listing.end(ended));
        }
    }

    // whether the feed carries a time with an overlap: a pass from it lists again what the pass before it listed
    private boolean overlaps() {
        return feed.carry().stream().anyMatch(carry -> carry.value() instanceof CarryStarted started
                && started.minus() != null && !started.minus().isZero());
    }

    // the values carried from the pass before that the feed still carries, by name
    private Map<String, Object> carried() {
        Map<String, Object> carried = new LinkedHashMap<>();
        feed.carry().forEach(carry -> {
            if (listing.carried().containsKey(carry.name())) {
                carried.put(carry.name(), listing.carried().get(carry.name()));
            }
        });
        return carried;
    }

    /**
     * The key of a feed that runs alone, as the start of a run or in a dry run: its call path is its id.
     *
     * @param feed the feed
     * @return the key, 16 hex digits
     */
    public static String key(Feed feed) {
        return Listing.key(Listing.FEED, feed.id());
    }

    // waits for a change; true when the paging has ended
    private boolean step(TaskGroup group) throws InterruptedException {
        boolean readAheadNow;
        Page head;
        lock.lockInterruptibly();
        try {
            while (!readyToReadAhead() && !changed(pages.peekFirst())) {
                changed.await();
            }
            readAheadNow = readyToReadAhead();
            if (readAheadNow) {
                prefetch = false;
            }
            head = pages.peekFirst();
        } finally {
            lock.unlock();
        }
        if (readAheadNow) {
            readAhead(group);
        }
        stepsDone(head);
        if (head.failure() != null) {
            throw new CompletionException(head.failure());
        }
        if (!head.isComplete()) {
            return false;
        }
        removeHead();
        complete(head);
        if (head.isEndOfStream() || head.ends()) {
            ended = head.isCut() ? null : head;
            return true;
        }
        if (isEmpty()) {
            // the page before is complete: nothing holds the entries back
            start(group, head.variables(), head.next());
        }
        return false;
    }

    private boolean readyToReadAhead() {
        return prefetch && last.isStepsDone() && last.failure() == null;
    }

    private static boolean isDone(Page page) {
        return page.isComplete() || page.failure() != null;
    }

    // the page is done, or its steps are done and that is not told yet
    private static boolean changed(Page page) {
        return isDone(page) || page.isStepsDone() && !page.isStepsTold();
    }

    // tells once that the steps of the oldest page not complete are done
    private void stepsDone(Page head) {
        if (head.isStepsDone() && !head.isStepsTold()) {
            head.stepsTold();
            events.pageStepsDone(feed.id());
        }
    }

    private void removeHead() {
        lock.lock();
        try {
            pages.pollFirst();
        } finally {
            lock.unlock();
        }
    }

    private boolean isEmpty() {
        lock.lock();
        try {
            return pages.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    // the last page asked for is followed by the next one, unless it ended the stream or the feed ends at it; the last
    // page is not complete yet, so the entries of the next one wait behind its record's slot. Its steps are done, so
    // its entries are in the stream before the slot
    private void readAhead(TaskGroup group) {
        Page page = last;
        if (page.isEndOfStream() || page.ends()) {
            return;
        }
        records.put(page, writer.reserveRecord());
        start(group, page.variables(), page.next());
    }

    // a page, on a thread of its own
    private void start(TaskGroup group, Map<String, Object> variables, Object value) {
        Page page;
        lock.lock();
        try {
            page = new Page(variables, value, listing, this);
            if (restartable) {
                // the first page of a pass from what an earlier pass left
                page.restartable();
                restartable = false;
            }
            pages.add(page);
            last = page;
            // a page asked for is pending until its items are counted, also when the read-ahead did not ask for it
            pending = 1;
        } finally {
            lock.unlock();
        }
        Map<String, Object> pageVariables = pageVariables(feed, variables, value);
        group.fork(() -> {
            events.pageStarted(feed.id());
            try {
                functions.page(feed, pageVariables, caller, page);
                page.complete();
            } catch (RuntimeException | Error e) {
                page.fail(e);
            }
        });
    }

    /**
     * The variables of a page: the feed's, and its paging value.
     *
     * @param feed      the feed
     * @param variables the feed's variables
     * @param value     the paging value of the page
     * @return the variables
     */
    public static Map<String, Object> pageVariables(Feed feed, Map<String, Object> variables, Object value) {
        Map<String, Object> pageVariables = new LinkedHashMap<>(variables);
        pageVariables.put(feed.start().name(), value);
        return pageVariables;
    }

    // the page is complete: it is kept, unless it has no items or the limit cut it; then the entries of the page after
    // it may be published, when it waits behind the page's record. A failure to publish them fails the feed as a failed
    // page does
    private void complete(Page page) {
        RecordSlot recordSlot = records.remove(page);
        if (isKept(page)) {
            PageRecord kept = listing.page(page);
            if (recordSlot == null) {
                writer.writeRecord(kept);
            } else {
                writer.write(recordSlot, kept);
            }
        }
        events.pageComplete(feed.id());
        if (recordSlot != null) {
            try {
                writer.done(recordSlot);
            } catch (RuntimeException e) {
                throw new CompletionException(e);
            }
        }
    }

    /**
     * Whether a complete page is kept: when it has items and the entry limit did not cut it.
     *
     * @param page the page
     * @return whether its record goes to the page topic
     */
    public static boolean isKept(Page page) {
        return page.expected() > 0 && !page.isCut();
    }

    /**
     * The fields of a complete page's record, as a dry run shows them: its kind and key, the feed, the values, its
     * paging value and its next value, or none when the feed ends at it.
     *
     * @param feed   the feed
     * @param key    the feed's key
     * @param values the hash of the values its request reads besides its paging value
     * @param page   the page
     * @return the fields, in the order written
     */
    public static ObjectNode fields(Feed feed, String key, String values, Page page) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put("kind", RecordPosition.PAGE);
        fields.put("key", key);
        fields.put(FUNCTION, feed.id());
        fields.put(VALUES, values);
        fields.set(PAGE, MarkValues.json(page.value()));
        fields.set(NEXT, MarkValues.json(page.ends() ? null : page.next()));
        return fields;
    }

    @Override
    public void expected(List<String> positions) {
        lock.lock();
        try {
            expectedTotal += positions.size();
            events.positionsExpected(feed.id(), positions.size());
            pending--;
            if (pending < 0) {
                throw new IllegalStateException("count-after-decrement < 0");
            }
            readAheadBelow();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void released(int positions) {
        lock.lock();
        try {
            releasedTotal += positions;
            events.positionsCompleted(feed.id(), positions);
            if (pending == 0) {
                readAheadBelow();
            }
        } finally {
            lock.unlock();
        }
    }

    // fewer positions counted and not released than the read-ahead: the next page is wanted
    private void readAheadBelow() {
        if (expectedTotal - releasedTotal < readAhead) {
            pending = 1;
            prefetch = true;
            changed.signalAll();
        }
    }

    @Override
    public void changed() {
        lock.lock();
        try {
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
