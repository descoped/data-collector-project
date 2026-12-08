package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetchFailedException;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The slots of the browsers, shared by every run of the process that names the same endpoints: a slot is one
 * connection to an endpoint, one browser that renders one page, so the pages rendered at once are at most the slots of
 * every endpoint. Slots are handed out in the order they are asked for (a fair semaphore), each from the endpoint with
 * the fewest in use; an endpoint whose connection failed rests for {@link #RESTING} and is taken again only when no
 * other has a free slot. A slot is given back once, however its page ended.
 */
final class SlotPool {

    /**
     * How long an endpoint whose connection failed is passed over.
     */
    static final Duration RESTING = Duration.ofSeconds(10);

    private final List<Endpoint> endpoints = new ArrayList<>();
    private final Semaphore free;
    private int next;

    /**
     * A pool of the endpoints, each with its slots.
     *
     * @param endpoints the endpoints
     * @param slots     the slots of each
     */
    SlotPool(List<URI> endpoints, int slots) {
        endpoints.forEach(endpoint -> this.endpoints.add(new Endpoint(endpoint, slots)));
        free = new Semaphore(endpoints.size() * slots, true);
    }

    /**
     * Takes a slot, waiting for one until the deadline.
     *
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return the slot, to close when its page is done
     * @throws IOException          when no slot is free before the deadline
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    Slot take(long deadline) throws IOException, InterruptedException {
        if (!free.tryAcquire(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
            throw new FetchFailedException("No slot of a browser was free within the time of the attempt");
        }
        synchronized (this) {
            long now = System.nanoTime();
            Endpoint chosen = null;
            for (int i = 0; i < endpoints.size(); i++) {
                Endpoint endpoint = endpoints.get((next + i) % endpoints.size());
                if (endpoint.used < endpoint.slots && (chosen == null || better(endpoint, chosen, now))) {
                    chosen = endpoint;
                }
            }
            next = (next + 1) % endpoints.size();
            if (chosen == null) {
                // a permit is a free slot of some endpoint: none free is a fault of the pool's count
                free.release();
                throw new IllegalStateException("The pool of the browser's slots lost count");
            }
            chosen.used++;
            return new Slot(chosen);
        }
    }

    // an endpoint that is not resting before one that is, then the one with fewer slots in use
    private static boolean better(Endpoint endpoint, Endpoint than, long now) {
        boolean resting = endpoint.resting(now);
        if (resting != than.resting(now)) {
            return !resting;
        }
        return endpoint.used < than.used;
    }

    /**
     * The slots in use now, for a test.
     *
     * @return the number
     */
    synchronized int used() {
        return endpoints.stream().mapToInt(endpoint -> endpoint.used).sum();
    }

    private static final class Endpoint {

        private final URI uri;
        private final int slots;
        private int used;
        private long restsUntil;
        private boolean rests;

        Endpoint(URI uri, int slots) {
            this.uri = uri;
            this.slots = slots;
        }

        boolean resting(long now) {
            return rests && now - restsUntil < 0;
        }
    }

    /**
     * A slot: the endpoint a page connects to. Closing it gives it back to the pool, once.
     */
    final class Slot implements AutoCloseable {

        private final Endpoint endpoint;
        private final AtomicBoolean given = new AtomicBoolean();

        private Slot(Endpoint endpoint) {
            this.endpoint = endpoint;
        }

        /**
         * The endpoint of the slot.
         *
         * @return its URL
         */
        URI endpoint() {
            return endpoint.uri;
        }

        /**
         * Says that the endpoint could not be reached: it rests for {@link #RESTING}.
         */
        void failed() {
            synchronized (SlotPool.this) {
                endpoint.rests = true;
                endpoint.restsUntil = System.nanoTime() + RESTING.toNanos();
            }
        }

        /**
         * Gives the slot back, the first time only.
         */
        @Override
        public void close() {
            if (given.compareAndSet(false, true)) {
                synchronized (SlotPool.this) {
                    endpoint.used--;
                }
                free.release();
            }
        }
    }
}
