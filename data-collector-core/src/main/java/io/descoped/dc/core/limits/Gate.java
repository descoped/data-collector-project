package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

/**
 * The places of one host (one budget key), shared by every run that reaches it: the one concurrent part of the
 * limiter. An attempt asks for a place and a start time ({@link #enter}); it gets both, or waits. It gives its place
 * back when its answer is in, or it is given up ({@link #release}), and the answer, when there is one, is told to the
 * {@link Controller}, whose {@link Decision} the gate applies at once:
 * <ul>
 * <li>a lower limit gives no new place until the count in flight is below it; places held are never taken back;</li>
 * <li>a pause stops every start until its time; a block stops every start while it is in force, and an attempt that
 * comes then fails at once ({@link HostBlockedException}), unless the settings say it waits and the block is not the
 * last;</li>
 * <li>a new spacing moves the next start at once: the next start is the last start plus the spacing in force.</li>
 * </ul>
 * The attempts waiting are served in the order they came (fair): only the first of them may start, and each of the
 * others waits until it is first. Every wait is interruptible, and an interrupted attempt leaves the line holding
 * nothing. One lock, held only to update the counts and the decision; the waits release it. The clock is
 * {@code System.nanoTime()}, given to the controller as a value.
 * <p>
 * The caps of the host are those of every run registered on it, combined to the strictest: the lowest
 * {@code at most n at once} and the longest spacing. A run that ends takes its caps with it.
 */
final class Gate {

    private final String host;
    private final LimitSettings settings;
    private final LongSupplier clock;
    private final Controller controller;
    private final ReentrantLock lock = new ReentrantLock();
    // the attempts waiting, in the order they came
    private final ArrayDeque<Waiter> waiting = new ArrayDeque<>();
    // the runs that use the host, with their caps
    private final Map<Object, Caps> runs = new IdentityHashMap<>();
    private Decision decision;
    private int inFlight;
    private long lastStartNanos;
    private boolean started;
    private long idleSinceNanos;
    // why the block in force came
    private String blockWhy = "";

    /**
     * A gate, with the controller of the run that reaches the host first: a source that declares
     * {@code at most n at once} starts at n and recovers to it; one that declares nothing starts at the run's places,
     * which it keeps as its ceiling, and cuts on the first bad signal. The retry budget allows at least as many
     * retries on top of its share as the run has places.
     *
     * @param host     the host
     * @param caps     the caps of the first run
     * @param places   the places of the first run ({@code data.collector.worker.threads})
     * @param settings the settings
     * @param random   the random the jitter is drawn from
     * @param clock    the clock, in nanoseconds
     */
    Gate(String host, Caps caps, int places, LimitSettings settings, RandomGenerator random, LongSupplier clock) {
        this.host = host;
        this.settings = settings;
        this.clock = clock;
        long now = clock.getAsLong();
        Defaults defaults = withRetries(settings.defaults(), places);
        this.controller = caps.atOnce() != null
                ? Controller.declared(caps, defaults, random, now)
                : Controller.startingAt(Math.max(1, places), caps, defaults, random, now);
        this.decision = controller.onIdle(now);
        this.idleSinceNanos = now;
    }

    String host() {
        return host;
    }

    // the retry budget's retries on top of its share: at least the places of the run, so that a burst of failures of
    // every attempt the run sends at once (a host that takes fewer than a run starts at) may each be tried again once
    private static Defaults withRetries(Defaults defaults, int places) {
        Defaults.Retries retries = defaults.retries();
        return new Defaults(defaults.windows(), defaults.cuts(), defaults.blocks(), defaults.baselines(),
                new Defaults.Retries(retries.ratio(), Math.max(retries.extra(), places), retries.span()),
                defaults.jitter());
    }

    /**
     * Registers a run on the host with its caps: the caps of the host become the strictest of every run's.
     *
     * @param run  the run
     * @param caps its caps
     * @param tell what the gate decided, to be told outside its lock
     */
    void register(Object run, Caps caps, List<Change> tell) {
        lock.lock();
        try {
            runs.put(run, caps);
            applyCaps(tell);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Removes a run from the host: its caps no longer hold.
     *
     * @param run  the run
     * @param tell what the gate decided
     */
    void unregister(Object run, List<Change> tell) {
        lock.lock();
        try {
            if (runs.remove(run) != null) {
                applyCaps(tell);
            }
            if (runs.isEmpty() && inFlight == 0) {
                idleSinceNanos = clock.getAsLong();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits for a place and a start time, in the order the attempts came.
     *
     * @param tell what the gate decided while it waited
     * @return the admission of the attempt, which holds a place until {@link #release}
     * @throws InterruptedException when the thread is interrupted while it waits; it holds no place then
     * @throws HostBlockedException when a block of the host is in force, and the attempt does not wait it out
     */
    Admission enter(List<Change> tell) throws InterruptedException {
        lock.lockInterruptibly();
        Waiter me = new Waiter(lock.newCondition());
        waiting.addLast(me);
        try {
            while (true) {
                long now = clock.getAsLong();
                apply(controller.onIdle(now), "time passed: a window ended, or the baseline is measured again", now, tell);
                Block block = decision.block();
                boolean blocked = block != null && block.inForce(now);
                if (blocked && (block.last() || !settings.waitForBlock())) {
                    throw new HostBlockedException(host, blockWhy, block.last());
                }
                if (waiting.peekFirst() != me || inFlight >= decision.limit()) {
                    me.condition.await();
                    continue;
                }
                long at = startAt(now, blocked ? block.untilNanos() : now);
                if (at - now > 0) {
                    me.condition.awaitNanos(at - now);
                    continue;
                }
                waiting.removeFirst();
                inFlight++;
                lastStartNanos = now;
                started = true;
                signalFirst();
                return new Admission(now, inFlight, decision.generation());
            }
        } catch (InterruptedException | RuntimeException e) {
            if (waiting.remove(me)) {
                signalFirst();
            }
            throw e;
        } finally {
            lock.unlock();
        }
    }

    // the earliest time the first in line may start: the last start plus the spacing, the end of a pause, the end of a
    // block it waits out
    private long startAt(long now, long blockEnds) {
        long at = now;
        if (started) {
            at = later(at, lastStartNanos + decision.spacing().toNanos());
        }
        at = later(at, decision.pauseUntilNanos());
        return later(at, blockEnds);
    }

    private static long later(long one, long other) {
        return other - one > 0 ? other : one;
    }

    /**
     * Gives a place back, and tells the controller the answer when there is one.
     *
     * @param admission the admission of the attempt
     * @param answer    its answer, or {@code null} when it was given up without one (an interrupt, a failure before
     *                  it was sent)
     * @param tell      what the gate decided
     */
    void release(Admission admission, Answer answer, List<Change> tell) {
        lock.lock();
        try {
            inFlight--;
            long now = clock.getAsLong();
            if (answer != null) {
                Block before = decision.block();
                Sample sample = new Sample(admission.startNanos(), later(admission.startNanos(), now),
                        answer.outcome(), answer.retryAfter(), admission.inFlight(), admission.generation());
                Decision next = controller.onSample(now, sample);
                if (next.block() != null && (before == null || before.count() != next.block().count())) {
                    blockWhy = answer.why();
                }
                apply(next, answer.why(), now, tell);
            }
            if (runs.isEmpty() && inFlight == 0) {
                idleSinceNanos = now;
            }
            signalFirst();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether a failed attempt may be tried again: no block is in force, and the host's retry budget is not spent.
     * A retry that may is counted against the budget.
     *
     * @return {@code true} when it may
     */
    boolean retry() {
        lock.lock();
        try {
            long now = clock.getAsLong();
            if (!controller.mayRetry(now)) {
                return false;
            }
            controller.onRetry(now);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the host is idle: no run uses it, no attempt is at it, and none has been for the given time.
     *
     * @param idle the time
     * @return {@code true} when it is
     */
    boolean idle(Duration idle) {
        lock.lock();
        try {
            return runs.isEmpty() && inFlight == 0 && waiting.isEmpty()
                    && clock.getAsLong() - idleSinceNanos >= idle.toNanos();
        } finally {
            lock.unlock();
        }
    }

    /**
     * The attempts in flight.
     *
     * @return the count
     */
    int inFlight() {
        lock.lock();
        try {
            return inFlight;
        } finally {
            lock.unlock();
        }
    }

    /**
     * What the gate holds now.
     *
     * @return the state
     */
    HostState state() {
        lock.lock();
        try {
            long now = clock.getAsLong();
            Block block = decision.block();
            HostState.BlockState blocked = block == null || !block.inForce(now) ? null
                    : new HostState.BlockState(block.why().name(),
                    block.last() ? Duration.ZERO : Duration.ofNanos(Math.max(0, block.untilNanos() - now)),
                    block.last(), block.count());
            Duration pause = Duration.ofNanos(Math.max(0, decision.pauseUntilNanos() - now));
            return new HostState(host, decision.limit(), inFlight, waiting.size(), decision.spacing(), pause,
                    blocked, runs.size());
        } finally {
            lock.unlock();
        }
    }

    // the caps of every run, combined to the strictest, given to the controller
    private void applyCaps(List<Change> tell) {
        Integer atOnce = null;
        Duration spacing = null;
        for (Caps caps : runs.values()) {
            if (caps.atOnce() != null) {
                atOnce = atOnce == null ? caps.atOnce() : Math.min(atOnce, caps.atOnce());
            }
            if (caps.minSpacing() != null) {
                spacing = spacing == null || caps.minSpacing().compareTo(spacing) > 0 ? caps.minSpacing() : spacing;
            }
        }
        long now = clock.getAsLong();
        apply(controller.onCaps(now, new Caps(atOnce, spacing, null, null)), "the caps of the runs on the host",
                now, tell);
        signalFirst();
    }

    // takes a decision, and notes what changed for the events: a limit, a pause that starts or grows, a new block
    private void apply(Decision next, String why, long now, List<Change> tell) {
        Decision before = decision;
        decision = next;
        if (next.limit() != before.limit()) {
            tell.add(new Change.Limit(before.limit(), next.limit(), why));
        }
        if (next.pauseUntilNanos() - now > 0 && next.pauseUntilNanos() - before.pauseUntilNanos() > 0) {
            tell.add(new Change.Pause(Duration.ofNanos(next.pauseUntilNanos() - now), why));
        }
        Block block = next.block();
        if (block != null && (before.block() == null || before.block().count() != block.count())) {
            tell.add(new Change.Blocked(blockWhy.isEmpty() ? why : blockWhy, block.last()));
            // every attempt waiting looks again: each fails at once, or waits out the block
            waiting.forEach(waiter -> waiter.condition.signal());
        }
    }

    private void signalFirst() {
        Waiter first = waiting.peekFirst();
        if (first != null) {
            first.condition.signal();
        }
    }

    /**
     * An attempt let through the gate: when it started, the attempts in flight then, itself included, and the
     * generation of the decision in force.
     *
     * @param startNanos when it started
     * @param inFlight   the attempts in flight then
     * @param generation the generation then
     */
    record Admission(long startNanos, int inFlight, long generation) {
    }

    /**
     * What the gate decided, to be told as events outside its lock.
     */
    sealed interface Change {

        /**
         * The limit changed.
         *
         * @param from the limit before
         * @param to   the limit now
         * @param why  why
         */
        record Limit(int from, int to, String why) implements Change {
        }

        /**
         * The host is paused.
         *
         * @param lasts how long from now
         * @param why  why
         */
        record Pause(Duration lasts, String why) implements Change {
        }

        /**
         * The host blocked dc.
         *
         * @param why  why
         * @param last whether the block ends the run's work on the host
         */
        record Blocked(String why, boolean last) implements Change {
        }
    }

    // an attempt in line, woken by its own condition; one waiter is told from another by identity
    private static final class Waiter {
        private final Condition condition;

        Waiter(Condition condition) {
            this.condition = condition;
        }
    }
}
