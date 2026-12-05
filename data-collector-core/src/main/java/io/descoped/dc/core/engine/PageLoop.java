package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.IsNull;
import io.descoped.dc.api.model.IsTrue;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.core.executor.CommittedPositions;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One run of a paginate: its pages, each on a thread of its own, read ahead, and completed in order on the thread
 * that runs the paginate.
 * <p>
 * The next page is asked for once the last page's steps are done, its {@code until} does not hold and it did not end
 * the stream, and the read-ahead wants it: when a page's items are counted, and again whenever positions are released,
 * while fewer positions than the read-ahead are counted and not released, over all pages so far, and no page is asked
 * for already. A page completes when its items are done: it is then kept, when the paginate keeps pages, it has items,
 * the entry limit did not cut it and an earlier run did not keep it last. The paging ends at a complete page that ended
 * the stream or whose {@code until} holds, seeing that page's {@code next} values only, as text. When no page is asked
 * for once the last page completes (read-ahead 0, or a page without items), the next one is asked for then. A page
 * that failed fails the paginate, in a {@link CompletionException}, when it is the oldest page not complete.
 * <p>
 * The loop tells, in order, when the steps of the oldest page not complete are done, and when it is complete; each
 * page tells when it starts, and the positions it expects and those the writer released.
 */
final class PageLoop implements Page.Listener {

    private final Paginate paginate;
    private final Frame caller;
    private final Functions functions;
    private final StreamWriter writer;
    private final CommittedPositions committed;
    private final Expressions expressions;
    private final EngineEvents events;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayDeque<Page> pages = new ArrayDeque<>();
    private Page last;
    private boolean prefetch;
    private long expectedTotal;
    private long releasedTotal;
    private int pending = 1;

    PageLoop(Paginate paginate, Frame caller, Functions functions, StreamWriter writer, CommittedPositions committed,
             Expressions expressions, EngineEvents events) {
        this.paginate = paginate;
        this.caller = caller;
        this.functions = functions;
        this.writer = writer;
        this.committed = committed;
        this.expressions = expressions;
        this.events = events;
    }

    /**
     * Runs the paginate until its paging ends.
     *
     * @param variables the paginate's variables
     * @throws InterruptedException when the thread is interrupted while it waits for a page
     */
    void run(Map<String, Object> variables) throws InterruptedException {
        try (TaskGroup group = TaskGroup.independent()) {
            start(group, variables, caller.document(), caller.body());
            while (!step(group)) {
                // the next page, or the next change
            }
            group.join();
        }
    }

    // waits for a change; true when the paging has ended
    private boolean step(TaskGroup group) throws InterruptedException {
        boolean readAhead;
        Page head;
        lock.lockInterruptibly();
        try {
            while (!readyToReadAhead() && !changed(pages.peekFirst())) {
                changed.await();
            }
            readAhead = readyToReadAhead();
            if (readAhead) {
                prefetch = false;
            }
            head = pages.peekFirst();
        } finally {
            lock.unlock();
        }
        if (readAhead) {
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
        if (head.isEndOfStream() || until(head)) {
            return true;
        }
        if (isEmpty()) {
            start(group, head);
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
            events.pageStepsDone(paginate.id());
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

    // the last page asked for is followed by the next one, unless it ended the stream or its until holds; an until
    // that fails here fails the run when the page completes
    private void readAhead(TaskGroup group) {
        Page page = last;
        if (page.isEndOfStream()) {
            return;
        }
        try {
            if (until(page)) {
                return;
            }
        } catch (RuntimeException e) {
            return;
        }
        start(group, page);
    }

    // the page after a page: the variables it started with and its next values
    private void start(TaskGroup group, Page previous) {
        Map<String, Object> variables = new LinkedHashMap<>(previous.variables());
        variables.putAll(previous.next());
        Fetched response = previous.fetched();
        start(group, variables, response == null ? null : Doc.of(response.body()), response == null ? null : response.body());
    }

    // a page, on a thread of its own; its call's arguments read the given document
    private void start(TaskGroup group, Map<String, Object> variables, Doc document, byte[] body) {
        Object cursor = cursor(paginate, variables);
        if (cursor == null && paginate.keepPages()) {
            // a kept page is written under its cursor; the message names the variable, never a value
            throw new IllegalStateException("The paginate " + paginate.id() + " keeps its pages, but the cursor variable "
                    + paginate.cursor().variable() + " of a page is not set");
        }
        Page page;
        lock.lock();
        try {
            page = new Page(variables, cursor, paginate.keepPages(), this);
            pages.add(page);
            last = page;
            // a page asked for is pending until its items are counted, also when the read-ahead did not ask for it
            pending = 1;
        } finally {
            lock.unlock();
        }
        Map<String, Object> pageVariables = new LinkedHashMap<>(variables);
        pageVariables.put(paginate.cursor().alias(), page.cursor());
        group.fork(() -> {
            events.pageStarted(paginate.id());
            try {
                functions.page(paginate.page(), pageVariables, document, body, caller, page);
                page.complete();
            } catch (RuntimeException | Error e) {
                page.fail(e);
            }
        });
    }

    /**
     * The cursor of a page: the value of its variable, which the check finds set on every path to the paginate. It is
     * null after a process step that did not set it (the check cannot see through one), or when a next value was null
     * and the until did not end the paging; a paginate that keeps its pages then fails before the page is asked for.
     *
     * @param paginate  the paginate
     * @param variables the variables the page starts with
     * @return the cursor, or {@code null}
     */
    static Object cursor(Paginate paginate, Map<String, Object> variables) {
        return variables.get(paginate.cursor().variable());
    }

    // the page is complete: it is kept, unless it has no items, the limit cut it, or an earlier run kept it last
    private void complete(Page page) {
        if (isKept(page, committed)) {
            writer.page(page.cursor().toString(), page.fetched().body(), page.fetched().info());
        }
        events.pageComplete(paginate.id());
    }

    /**
     * Whether a complete page is kept: when its paginate keeps pages, it has items, the entry limit did not cut it and
     * an earlier run did not keep it last.
     *
     * @param page      the page
     * @param committed what an earlier run committed
     * @return whether its document goes to the page topic
     */
    static boolean isKept(Page page, CommittedPositions committed) {
        return page.isKept() && page.expected() > 0 && !page.isCut() && !committed.isCommittedPage(page.cursor());
    }

    private boolean until(Page page) {
        return until(paginate, page.next(), expressions);
    }

    /**
     * Whether the {@code until} of a paginate holds for a page. It sees that page's next values only, as text, without
     * {@code ENV}. A failure of the expression is the run's as it is; a value that is not a boolean is a failure of
     * the paginate.
     *
     * @param paginate    the paginate
     * @param next        the page's next values
     * @param expressions the expressions of the run
     * @return whether the paging ends at the page
     * @throws CompletionException when the value of the expression is not a boolean
     */
    static boolean until(Paginate paginate, Map<String, Object> next, Expressions expressions) {
        return switch (paginate.until()) {
            case IsNull isNull -> next.get(isNull.variable()) == null;
            case IsTrue isTrue -> isTrue(expressions.expression(Expressions.text(isTrue.expression()))
                    .value(Expressions.bare(next)));
        };
    }

    private static boolean isTrue(Object value) {
        try {
            return (Boolean) value;
        } catch (ClassCastException | NullPointerException e) {
            throw new CompletionException(e);
        }
    }

    @Override
    public void expected(List<String> positions) {
        lock.lock();
        try {
            expectedTotal += positions.size();
            events.positionsExpected(paginate.id(), positions.size());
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
            events.positionsCompleted(paginate.id(), positions);
            if (pending == 0) {
                readAheadBelow();
            }
        } finally {
            lock.unlock();
        }
    }

    // fewer positions counted and not released than the read-ahead: the next page is wanted
    private void readAheadBelow() {
        if (expectedTotal - releasedTotal < paginate.readAhead()) {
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
