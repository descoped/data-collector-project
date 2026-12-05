package io.descoped.dc.api;

import io.descoped.dc.api.ids.TimeOrderedIds;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The correlation ids of a request, in the order they were added; a document's manifest holds them.
 */
public class CorrelationIds {

    final Deque<UUID> correlationIds = new ConcurrentLinkedDeque<>();
    final Lock lock = new ReentrantLock();

    private CorrelationIds() {
    }

    /**
     * Creates empty correlation ids.
     *
     * @return the correlation ids
     */
    public static CorrelationIds create() {
        return new CorrelationIds();
    }

    /**
     * Adds a new time-ordered id.
     *
     * @return the id
     */
    public UUID add() {
        UUID uuid = TimeOrderedIds.generate();
        correlationIds.add(uuid);
        return uuid;
    }

    /**
     * A copy of the ids.
     *
     * @return the ids, or an empty list if the lock is not acquired within one second
     */
    public List<UUID> get() {
        try {
            if (lock.tryLock(1, TimeUnit.SECONDS)) {
                try {
                    return new ArrayList<>(correlationIds);
                } finally {
                    lock.unlock();
                }
            }
            return Collections.emptyList();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }
}
