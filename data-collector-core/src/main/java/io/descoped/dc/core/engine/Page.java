package io.descoped.dc.core.engine;

import java.util.List;
import java.util.Map;

/**
 * One page of a feed: the variables it started with, its paging value, and what its thread tells its feed as it goes:
 * the response, how many items it has, its next value and whether its stop holds once its steps are done, whether it
 * ended the stream, and at last that it is complete or failed.
 */
final class Page implements Slot.Owner {

    /**
     * What a page tells its feed.
     */
    interface Listener {
        /**
         * The page's items are counted.
         *
         * @param positions their positions, in the page's order
         */
        void expected(List<String> positions);

        /**
         * Slots of the page were released by the writer.
         *
         * @param count how many
         */
        void released(int count);

        /**
         * Something about a page changed: its steps are done, it is complete, or it failed.
         */
        void changed();
    }

    private final Map<String, Object> variables;
    private final Object value;
    private final boolean committed;
    private final Listener listener;
    private final Slot gate;
    private volatile Fetched fetched;
    private volatile int expected;
    private volatile boolean endOfStream;
    private volatile boolean cut;
    private volatile Object next;
    private volatile boolean stops;
    private volatile boolean stepsDone;
    // read and written by the thread of the feed alone
    private boolean stepsTold;
    private Slot following;
    private volatile boolean complete;
    private volatile Throwable failure;

    /**
     * A page.
     *
     * @param variables the variables the page started with, without its paging value
     * @param value     its paging value
     * @param committed whether an earlier run completed and kept the page last, so that the feed resumed at it
     * @param listener  told what happens to the page
     */
    Page(Map<String, Object> variables, Object value, boolean committed, Listener listener) {
        this(variables, value, committed, listener, null);
    }

    /**
     * A page of a feed whose entries wait for the page before it.
     *
     * @param variables the variables the page started with, without its paging value
     * @param value     its paging value
     * @param committed whether an earlier run completed and kept the page last, so that the feed resumed at it
     * @param listener  told what happens to the page
     * @param gate      the slot that holds the page's entries back until the page before it is complete
     *                  ({@link StreamWriter#gate()}), or {@code null} when nothing holds them back
     */
    Page(Map<String, Object> variables, Object value, boolean committed, Listener listener, Slot gate) {
        this.variables = variables;
        this.value = value;
        this.committed = committed;
        this.listener = listener;
        this.gate = gate;
    }

    /**
     * The variables the page started with, without its paging value.
     *
     * @return the variables
     */
    Map<String, Object> variables() {
        return variables;
    }

    /**
     * The paging value of the page.
     *
     * @return the value
     */
    Object value() {
        return value;
    }

    /**
     * Whether an earlier run completed and kept the page last: its document is not kept again, and its entries up to
     * the last committed one are not written again.
     *
     * @return whether it is committed
     */
    boolean isCommitted() {
        return committed;
    }

    /**
     * The slot that holds the page's entries back until the page before it is complete.
     *
     * @return the slot, or {@code null} when nothing holds them back
     */
    Slot gate() {
        return gate;
    }

    /**
     * The gate of the page after this one, which the feed opens when this page is complete.
     *
     * @return the gate, or {@code null} when no page after it waits for it
     */
    Slot following() {
        return following;
    }

    // the feed asked for the page after this one before this one was complete: its entries wait for this page
    void following(Slot nextGate) {
        this.following = nextGate;
    }

    Fetched fetched() {
        return fetched;
    }

    void fetched(Fetched response) {
        this.fetched = response;
    }

    int expected() {
        return expected;
    }

    void expected(List<String> positions) {
        this.expected = positions.size();
        listener.expected(positions);
    }

    boolean isEndOfStream() {
        return endOfStream;
    }

    void endOfStream() {
        this.endOfStream = true;
    }

    boolean isCut() {
        return cut;
    }

    // the entry limit ended the stream in this page, before its last item
    void cut() {
        this.cut = true;
        this.endOfStream = true;
    }

    /**
     * The paging value of the page after it, once its steps are done.
     *
     * @return the value, or {@code null} when there is none
     */
    Object next() {
        return next;
    }

    /**
     * Whether the feed ends at the page, once its steps are done: its next value is {@code null}, or its stop holds.
     * A page without items ends the stream instead.
     *
     * @return whether the feed ends at it
     */
    boolean ends() {
        return next == null || stops;
    }

    boolean isStepsDone() {
        return stepsDone;
    }

    /**
     * The page's steps are done.
     *
     * @param nextValue its next value, or {@code null}
     * @param stop      whether its stop holds
     */
    void stepsDone(Object nextValue, boolean stop) {
        if (!stepsDone) {
            this.next = nextValue;
            this.stops = stop;
            this.stepsDone = true;
            listener.changed();
        }
    }

    boolean isStepsTold() {
        return stepsTold;
    }

    // the feed told that the page's steps are done
    void stepsTold() {
        this.stepsTold = true;
    }

    boolean isComplete() {
        return complete;
    }

    void complete() {
        stepsDone(next, stops);
        this.complete = true;
        listener.changed();
    }

    Throwable failure() {
        return failure;
    }

    void fail(Throwable cause) {
        this.failure = cause;
        listener.changed();
    }

    @Override
    public void released(int count) {
        listener.released(count);
    }
}
