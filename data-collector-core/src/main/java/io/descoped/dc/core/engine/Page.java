package io.descoped.dc.core.engine;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One page of a paginate: the variables it started with, its cursor, and what its thread tells its paginate as it
 * goes: the response, how many items it has, its {@code next} values once its steps are done, whether it ended the
 * stream, and at last that it is complete or failed.
 */
final class Page implements Slot.Owner {

    /**
     * What a page tells its paginate.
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
    private final Object cursor;
    private final boolean kept;
    private final Listener listener;
    private volatile Fetched fetched;
    private volatile int expected;
    private volatile boolean endOfStream;
    private volatile boolean cut;
    private volatile Map<String, Object> next = Map.of();
    private volatile boolean stepsDone;
    // read and written by the thread of the paginate alone
    private boolean stepsTold;
    private volatile boolean complete;
    private volatile Throwable failure;

    Page(Map<String, Object> variables, Object cursor, boolean kept, Listener listener) {
        this.variables = variables;
        this.cursor = cursor;
        this.kept = kept;
        this.listener = listener;
    }

    /**
     * The variables the page started with, without its cursor.
     *
     * @return the variables
     */
    Map<String, Object> variables() {
        return variables;
    }

    Object cursor() {
        return cursor;
    }

    /**
     * The position the page is kept at, which tells what an earlier run committed of it; {@code null} for a page
     * that is not kept.
     *
     * @return the position, or {@code null}
     */
    Object position() {
        return kept ? cursor : null;
    }

    boolean isKept() {
        return kept;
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

    Map<String, Object> next() {
        return next;
    }

    boolean isStepsDone() {
        return stepsDone;
    }

    void stepsDone(Map<String, Object> nextValues) {
        if (!stepsDone) {
            this.next = new LinkedHashMap<>(nextValues);
            this.stepsDone = true;
            listener.changed();
        }
    }

    boolean isStepsTold() {
        return stepsTold;
    }

    // the paginate told that the page's steps are done
    void stepsTold() {
        this.stepsTold = true;
    }

    boolean isComplete() {
        return complete;
    }

    void complete() {
        stepsDone(next);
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
