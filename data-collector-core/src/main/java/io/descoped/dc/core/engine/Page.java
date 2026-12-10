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
    private final Listing listing;
    private final Listener listener;
    private volatile Fetched fetched;
    private volatile List<String> positions = List.of();
    private volatile int skipped;
    private volatile boolean endOfStream;
    private volatile boolean cut;
    private volatile Object next;
    private volatile boolean stops;
    private volatile Map<String, Object> carried = Map.of();
    private volatile boolean stepsDone;
    // the first page of a pass from what an earlier pass left, whose refusal by a restart status starts the pass over
    private volatile boolean restartable;
    // read and written by the thread of the feed alone
    private boolean stepsTold;
    private volatile boolean complete;
    private volatile Throwable failure;

    /**
     * A page.
     *
     * @param variables the variables the page started with, without its paging value
     * @param value     its paging value
     * @param listing   the listing of its feed, or {@code null} for a page of a dry run, which writes no record
     * @param listener  told what happens to the page
     */
    Page(Map<String, Object> variables, Object value, Listing listing, Listener listener) {
        this.variables = variables;
        this.value = value;
        this.listing = listing;
        this.listener = listener;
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
     * The listing of the page's feed.
     *
     * @return the listing, or {@code null} for a page of a dry run
     */
    Listing listing() {
        return listing;
    }

    Fetched fetched() {
        return fetched;
    }

    void fetched(Fetched response) {
        this.fetched = response;
    }

    int expected() {
        return positions.size();
    }

    /**
     * The positions of the page's items, in its order, once they are counted.
     *
     * @return the positions
     */
    List<String> positions() {
        return positions;
    }

    /**
     * How many of the page's items an earlier run wrote, which this one does not write again.
     *
     * @return the count
     */
    int skipped() {
        return skipped;
    }

    /**
     * The page's items are counted.
     *
     * @param itemPositions their positions, in the page's order
     * @param skippedCount  how many of them are not written again
     */
    void expected(List<String> itemPositions, int skippedCount) {
        this.positions = List.copyOf(itemPositions);
        this.skipped = skippedCount;
        listener.expected(itemPositions);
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

    /**
     * The values the feed's pass carries to the next, read on this page when the pass ends at it.
     *
     * @return the values by name, in the order written; empty when the pass does not end here or carries none
     */
    Map<String, Object> carried() {
        return carried;
    }

    /**
     * The values the feed's pass carries, read on this page, where the pass ends; told before its steps are done.
     *
     * @param values the values by name
     */
    void carried(Map<String, Object> values) {
        this.carried = Map.copyOf(values);
    }

    /**
     * Whether the pass of the feed ends at this page, once its steps are done: the feed ends at it, or it has no
     * items; and the entry limit did not cut it.
     *
     * @return whether the pass ends here
     */
    boolean endsPass() {
        return !cut && (endOfStream || ends());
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

    /**
     * Makes the page the one whose refusal by a status of its feed's {@code restart when status} starts the pass over.
     */
    void restartable() {
        restartable = true;
    }

    /**
     * Whether a refusal by a restart status starts the pass over.
     *
     * @return whether it does
     */
    boolean isRestartable() {
        return restartable;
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
