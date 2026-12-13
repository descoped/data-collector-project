package io.descoped.dc.core.engine;

import java.util.List;
import java.util.Map;

/**
 * One page of a feed: the variables it started with, its paging value, and what its thread tells its feed as it goes:
 * the response, how many items it has, its next value and whether its stop holds once its steps are done, whether it
 * ended the stream, and at last that it is complete or failed.
 */
public final class Page implements Slot.Owner {

    /**
     * What a page tells its feed.
     */
    public interface Listener {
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
    public Page(Map<String, Object> variables, Object value, Listing listing, Listener listener) {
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
    public Map<String, Object> variables() {
        return variables;
    }

    /**
     * The paging value of the page.
     *
     * @return the value
     */
    public Object value() {
        return value;
    }

    /**
     * The listing of the page's feed.
     *
     * @return the listing, or {@code null} for a page of a dry run
     */
    public Listing listing() {
        return listing;
    }

    public Fetched fetched() {
        return fetched;
    }

    public void fetched(Fetched response) {
        this.fetched = response;
    }

    public int expected() {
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
    public void expected(List<String> itemPositions, int skippedCount) {
        this.positions = List.copyOf(itemPositions);
        this.skipped = skippedCount;
        listener.expected(itemPositions);
    }

    public boolean isEndOfStream() {
        return endOfStream;
    }

    public void endOfStream() {
        this.endOfStream = true;
    }

    public boolean isCut() {
        return cut;
    }

    // the entry limit ended the stream in this page, before its last item
    public void cut() {
        this.cut = true;
        this.endOfStream = true;
    }

    /**
     * The paging value of the page after it, once its steps are done.
     *
     * @return the value, or {@code null} when there is none
     */
    public Object next() {
        return next;
    }

    /**
     * Whether the feed ends at the page, once its steps are done: its next value is {@code null}, or its stop holds.
     * A page without items ends the stream instead.
     *
     * @return whether the feed ends at it
     */
    public boolean ends() {
        return next == null || stops;
    }

    /**
     * The values the feed's pass carries to the next, read on this page when the pass ends at it.
     *
     * @return the values by name, in the order written; empty when the pass does not end here or carries none
     */
    public Map<String, Object> carried() {
        return carried;
    }

    /**
     * The values the feed's pass carries, read on this page, where the pass ends; told before its steps are done.
     *
     * @param values the values by name
     */
    public void carried(Map<String, Object> values) {
        this.carried = Map.copyOf(values);
    }

    public boolean isStepsDone() {
        return stepsDone;
    }

    /**
     * The page's steps are done.
     *
     * @param nextValue its next value, or {@code null}
     * @param stop      whether its stop holds
     */
    public void stepsDone(Object nextValue, boolean stop) {
        if (!stepsDone) {
            this.next = nextValue;
            this.stops = stop;
            this.stepsDone = true;
            listener.changed();
        }
    }

    public boolean isStepsTold() {
        return stepsTold;
    }

    // the feed told that the page's steps are done
    public void stepsTold() {
        this.stepsTold = true;
    }

    public boolean isComplete() {
        return complete;
    }

    public void complete() {
        stepsDone(next, stops);
        this.complete = true;
        listener.changed();
    }

    public Throwable failure() {
        return failure;
    }

    /**
     * Makes the page the one whose refusal by a status of its feed's {@code restart when status} starts the pass over.
     */
    public void restartable() {
        restartable = true;
    }

    /**
     * Whether a refusal by a restart status starts the pass over.
     *
     * @return whether it does
     */
    public boolean isRestartable() {
        return restartable;
    }

    public void fail(Throwable cause) {
        this.failure = cause;
        listener.changed();
    }

    @Override
    public void released(int count) {
        listener.released(count);
    }
}
