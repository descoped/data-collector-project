package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Rate;
import io.descoped.dc.api.model.Source;

import java.net.URI;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * What a source allows, held for one run: at most so many requests to the host of the source's URL in flight at
 * once ({@code at most 4 at once}), and at most so many sent in a second or a minute ({@code at most 10 per second}),
 * spaced evenly, one each {@code 1 s / 10}. Every attempt of every request of the run to that host passes here, those
 * of the logins and of a feed's start too, whatever page or item sends it; an attempt to another host does not. An
 * attempt is in flight from when it is sent until its answer is in, or it is given up.
 * <p>
 * The attempts wait in the order they come: a fair semaphore for those at once, and the next free time to send for
 * the rate, which each attempt takes in turn. A wait is on the thread of the request and ends when the thread is
 * interrupted, so a run that is stopped stops at once.
 */
final class HostLimits {

    /**
     * No limit: a source without them, or a dry run, which sends nothing.
     */
    static final HostLimits NONE = new HostLimits(null, null, 0);

    // the pass of an attempt to another host, or with no limit
    private static final Pass FREE = () -> {
    };

    // the host of the source's URL, in lower case, or null for no limit
    private final String host;
    private final Semaphore atOnce;
    // the time between two attempts, in nanoseconds; 0 for no rate
    private final long interval;
    private final Object lock = new Object();
    // the System.nanoTime() at which the next attempt may be sent
    private long next = System.nanoTime();

    private HostLimits(String host, Integer atOnce, long interval) {
        this.host = host;
        this.atOnce = atOnce == null ? null : new Semaphore(atOnce, true);
        this.interval = interval;
    }

    /**
     * The limits of a source, for the host of its URL.
     *
     * @param source the source of the specification, or {@code null}
     * @param url    its URL, filled in, or {@code null}
     * @return the limits; {@link #NONE} when the source has none, or its URL has no host
     */
    static HostLimits of(Source source, String url) {
        if (source == null || url == null || (source.atOnce() == null && source.rate() == null)) {
            return NONE;
        }
        String host = host(url);
        if (host == null) {
            return NONE;
        }
        Rate rate = source.rate();
        long interval = rate == null ? 0 : rate.per().getDuration().toNanos() / rate.requests();
        return new HostLimits(host, source.atOnce(), interval);
    }

    /**
     * Waits until an attempt to a URL may be sent, and holds its place among those at once until the pass is closed.
     *
     * @param url the URL of the attempt
     * @return the pass, which is closed when the attempt's answer is in or it is given up
     * @throws InterruptedException when the thread is interrupted while it waits; the attempt holds no place then
     */
    Pass enter(String url) throws InterruptedException {
        if (host == null || !host.equals(host(url))) {
            return FREE;
        }
        if (atOnce != null) {
            atOnce.acquire();
        }
        try {
            if (interval > 0) {
                long wait;
                synchronized (lock) {
                    long now = System.nanoTime();
                    long slot = next - now > 0 ? next : now;
                    // the slot is taken before the wait: an attempt interrupted while it waits (only while the run
                    // stops) leaves its slot unused, which is harmless
                    next = slot + interval;
                    wait = slot - now;
                }
                if (wait > 0) {
                    TimeUnit.NANOSECONDS.sleep(wait);
                }
            }
        } catch (InterruptedException | RuntimeException e) {
            release();
            throw e;
        }
        return this::release;
    }

    private void release() {
        if (atOnce != null) {
            atOnce.release();
        }
    }

    // the host of a URL, in lower case, or null when it has none
    private static String host(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The place of one attempt among those in flight at once.
     */
    @FunctionalInterface
    interface Pass extends AutoCloseable {

        /**
         * Gives the place back.
         */
        @Override
        void close();
    }
}
