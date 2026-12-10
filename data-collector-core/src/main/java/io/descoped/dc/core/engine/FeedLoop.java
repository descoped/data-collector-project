package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;

import java.util.ArrayDeque;
import java.util.HashSet;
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
 * The first page starts from where an earlier run of the same feed, with the same parameters, stopped (the summary of
 * its key in the state the run read, {@link TopicState#summary}), or else from the feed's start; a start that gives
 * nothing asks for no page. The next page is asked for once the last page's steps are done, the feed does not end at it
 * and it did not end the stream, and the read-ahead wants it: when a page's items are counted, and again whenever
 * positions are released, while fewer positions than the read-ahead are counted and not released, over all pages so
 * far, and no page is asked for already. A page completes when its items are done: it is then kept, as a record of its
 * key, when it has items, the entry limit did not cut it and an earlier run did not keep it last. The paging ends at a
 * complete page that ended the stream or that the feed ends at: its next value is {@code null}, or its stop holds. When
 * no page is asked for once the last page completes (read-ahead 0, or a page without items), the next one is asked for
 * then. A page that failed fails the feed, in a {@link CompletionException}, when it is the oldest page not complete.
 * <p>
 * The record of a page is kept before any entry of a page after it is published: when the page after it is asked for
 * before the page is complete, the page's record has its slot in the stream before the entries of the page after it
 * ({@link StreamWriter#record()}), and the slot is done when the page is complete, after its mark is kept, or once it
 * is known not to be kept. So a stop leaves the
 * topic's last position at most in the page after the last record, where a resumed run looks for it
 * ({@link TopicState}). The pages are still read ahead, and the entries of a page published as they are done:
 * only the page boundary waits, the entries of a page held until the page before it is complete.
 * <p>
 * The loop tells, in order, when the steps of the oldest page not complete are done, and when it is complete; each
 * page tells when it starts, and the positions it expects and those the writer released.
 */
final class FeedLoop implements Page.Listener {

    // the kind of listing a feed is, and the fields of its records
    private static final String KIND = "feed";
    private static final String FUNCTION = "function";
    private static final String VALUES = "values";
    // the content key of a page's document in the page topic, and the field of its paging value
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
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayDeque<Page> pages = new ArrayDeque<>();
    // the feed's thread alone: the record slot of a page the page after it waits behind, by page
    private final Map<Page, RecordSlot> records = new IdentityHashMap<>();
    private String values;
    private String key;
    private Page last;
    private boolean prefetch;
    private long expectedTotal;
    private long releasedTotal;
    private int pending = 1;

    FeedLoop(Feed feed, Frame caller, Functions functions, StreamWriter writer, TopicState committed,
             EngineEvents events, int readAhead, Masking masking) {
        this.feed = feed;
        this.caller = caller;
        this.functions = functions;
        this.writer = writer;
        this.committed = committed;
        this.events = events;
        this.readAhead = readAhead;
        this.masking = masking;
    }

    /**
     * Runs the feed until its paging ends.
     *
     * @param variables the feed's variables
     * @throws InterruptedException when the thread is interrupted while it waits for a page
     */
    void run(Map<String, Object> variables) throws InterruptedException {
        values = values(feed, variables, masking);
        key = key(feed);
        ObjectNode summary = committed.summary(key);
        boolean resumes = summary != null && values.equals(summary.path(VALUES).asText(null));
        Object next = resumes ? MarkValues.value(summary.get(NEXT)) : null;
        Object first = !resumes ? functions.start(feed, variables, caller)
                : next != null ? next : MarkValues.value(summary.get(PAGE));
        if (first == null) {
            return;
        }
        try (TaskGroup group = TaskGroup.independent()) {
            start(group, variables, first, resumes && next == null);
            while (!step(group)) {
                // the next page, or the next change
            }
            group.join();
        }
    }

    /**
     * The key of a feed: the records of its pages are under it.
     *
     * @param feed the feed
     * @return the key, 16 hex digits
     */
    static String key(Feed feed) {
        return MarkValues.key(KIND, feed.id());
    }

    /**
     * The hash of the values of a feed's parameters, which the record of each of its pages holds: each parameter the
     * feed declares, in order, by its name and its value as text ({@code null} for none). A value under a secret name is
     * left out: a parameter whose name is secret ({@link Masking#isSecret}, which holds for every header a login
     * gives), and one that a header of the feed whose name is secret reads, so no digest of a secret reaches the
     * stream and a new key or token does not start the feed over. Nothing else counts: the parameters of the
     * specification are not the feed's, and a run with other ones resumes the feed as the same, unless its topic reads
     * them. The same feed with other parameters (another folder, another job) is another feed to a later run.
     *
     * @param feed      the feed
     * @param variables the variables the feed starts with, its parameters among them
     * @param masking   what tells a secret name
     * @return the hash ({@link MarkValues#hash})
     */
    static String values(Feed feed, Map<String, Object> variables, Masking masking) {
        Set<String> underASecret = new HashSet<>();
        feed.headers().forEach((header, headerValues) -> {
            if (masking.isSecret(header)) {
                headerValues.forEach(value -> underASecret.addAll(Values.names(value)));
            }
        });
        Map<String, String> read = new LinkedHashMap<>();
        for (String name : feed.parameters()) {
            if (!masking.isSecret(name) && !underASecret.contains(name)) {
                read.put(name, variables.containsKey(name) ? ValueText.of(variables.get(name)) : null);
            }
        }
        return MarkValues.hash(read);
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
            return true;
        }
        if (isEmpty()) {
            // the page before is complete: nothing holds the entries back
            start(group, head.variables(), head.next(), false);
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
        records.put(page, writer.record());
        start(group, page.variables(), page.next(), false);
    }

    // a page, on a thread of its own
    private void start(TaskGroup group, Map<String, Object> variables, Object value, boolean committedPage) {
        Page page;
        lock.lock();
        try {
            page = new Page(variables, value, committedPage, this);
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
    static Map<String, Object> pageVariables(Feed feed, Map<String, Object> variables, Object value) {
        Map<String, Object> pageVariables = new LinkedHashMap<>(variables);
        pageVariables.put(feed.start().name(), value);
        return pageVariables;
    }

    // the page is complete: it is kept, unless it has no items, the limit cut it, or an earlier run kept it last; then
    // the entries of the page after it may be published, when it waits behind the page's record. A failure to publish
    // them fails the feed as a failed page does
    private void complete(Page page) {
        RecordSlot record = records.remove(page);
        if (isKept(page)) {
            PageRecord kept = record(feed, key, values, page);
            if (record == null) {
                writer.record(kept);
            } else {
                writer.write(record, kept);
            }
        }
        events.pageComplete(feed.id());
        if (record != null) {
            try {
                writer.done(record);
            } catch (RuntimeException e) {
                throw new CompletionException(e);
            }
        }
    }

    /**
     * Whether a complete page is kept: when it has items, the entry limit did not cut it and an earlier run did not
     * keep it last.
     *
     * @param page the page
     * @return whether its document goes to the page topic
     */
    static boolean isKept(Page page) {
        return page.expected() > 0 && !page.isCut() && !page.isCommitted();
    }

    /**
     * The fields of a complete page's record: the feed, the values, its paging value and its next value, or none when
     * the feed ends at it.
     *
     * @param feed   the feed
     * @param key    the feed's key
     * @param values the hash of the values its request reads besides its paging value
     * @param page   the page
     * @return the fields, in the order written
     */
    static ObjectNode fields(Feed feed, String key, String values, Page page) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put("kind", RecordPosition.PAGE);
        fields.put("key", key);
        fields.put(FUNCTION, feed.id());
        fields.put(VALUES, values);
        fields.set(PAGE, MarkValues.json(page.value()));
        fields.set(NEXT, MarkValues.json(page.ends() ? null : page.next()));
        return fields;
    }

    // the record of a complete page, with the page as the source sent it
    private static PageRecord record(Feed feed, String key, String values, Page page) {
        ObjectNode fields = fields(feed, key, values, page);
        fields.remove("kind");
        fields.remove("key");
        ObjectNode summary = JsonNodeFactory.instance.objectNode();
        summary.put("kind", KIND);
        summary.setAll(fields);
        return new PageRecord(RecordPosition.PAGE, key, fields, summary, PAGE, page.fetched().body(),
                page.fetched().info());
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
