package io.descoped.dc.core.engine;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The entry limit of a run, counted as today's engine counts it: once a limit is set, the count adds one for each
 * {@code items} step that runs and one for each item started, from -1; an item is not started once the count has
 * reached the limit, and the stream ends there. So {@code limit 26 entries} on pages of 10 writes 24 entries.
 */
final class EntryLimit {

    private final Long limit;
    private final AtomicLong count;

    /**
     * A limit with its count.
     *
     * @param limit the limit, or {@code null} for none
     * @param count the count, kept by the worker over its runs
     */
    EntryLimit(Long limit, AtomicLong count) {
        this.limit = limit;
        this.count = count;
    }

    /**
     * An {@code items} step runs.
     */
    void itemsStep() {
        if (limit != null) {
            count.incrementAndGet();
        }
    }

    /**
     * Whether the next item would pass the limit.
     *
     * @return whether the stream ends before it
     */
    boolean isReached() {
        return limit != null && count.get() >= limit;
    }

    /**
     * An item starts.
     */
    void itemStarted() {
        if (count.get() > -1) {
            count.incrementAndGet();
        }
    }
}
