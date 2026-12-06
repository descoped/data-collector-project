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
 * <li>a pause stops every start until its time; a block stops every start until its cool-down ends, and an attempt
 * that comes then fails at once ({@link HostBlockedException}), unless its run's settings say it waits;</li>
 * <li>a new spacing moves the next start at once: the next start is the last start plus the spacing in force.</li>
 * </ul>
 * The attempts waiting are served in the order they came (fair): only the first of them may start, and each of the
 * others waits until it is first. Every wait is interruptible, and an interrupted attempt leaves the line holding
 * nothing. One lock, held only to update the counts and the decision; the waits release it. The clock is
 * {@code System.nanoTime()}, given to the controller as a value.
 * <p>
 * <b>Caps.</b> The caps of the host are those of the runs registered on it now, combined: the lowest
 * {@code at most n at once} a run declares, never more than the places of the runs together (a run never has more
 * attempts in flight than its places), and the longest spacing. A run that ends takes its caps with it, so what one
 * run declared never binds a later run. Where the controller starts (what the first run declares, or its places) holds
 * only when the gate is made.
 * <p>
 * <b>Blocks.</b> Every block of the host lifts after its cool-down; the gate counts, for each run registered, the
 * blocks that started while it was. A run that met {@link LimitSettings#blocksPerRun()} of them has ended its work on
 * the host: each of its attempts there fails at once, while other runs, and runs that start later, probe the host
 * after the cool-down.
 */
final class Gate {

    private final String host;
    private final LongSupplier clock;
    private final Controller controller;
    private final ReentrantLock lock = new ReentrantLock();
    // the attempts waiting, in the order they came
    private final ArrayDeque<Waiter> waiting = new ArrayDeque<>();
    // the runs that use the host, with their caps, places, settings and the blocks they met
    private final Map<Object, RunOnHost> runs = new IdentityHashMap<>();
    private Decision decision;
    private int inFlight;
    private long lastStartNanos;
    private boolean started;
    private long idleSinceNanos;
    // why the block in force came
    private String blockWhy = "";

    /**
     * A gate, with the controller of the run that reaches the host first: a source that declares
     * {@code at most n at once} starts at n; one that declares nothing starts at the run's places. Either is only a
     * start: the caps of the runs registered bound it from then. The retry budget allows at least as many retries on
     * top of its share as the first run has places.
     *
     * @param host     the host
     * @param caps     the caps of the first run
     * @param places   the places of the first run ({@code data.collector.worker.threads})
     * @param settings the settings of the first run
     * @param random   the random the jitter is drawn from
     * @param clock    the clock, in nanoseconds
     */
    Gate(String host, Caps caps, int places, LimitSettings settings, RandomGenerator random, LongSupplier clock) {
        this.host = host;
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
     * Registers a run on the host: the caps of the host become those of the runs registered now.
     *
     * @param run      the run
     * @param caps     its caps
     * @param places   its places
     * @param settings its settings
     * @param tell     what the gate decided, to be told outside its lock
     */
    void register(Object run, Caps caps, int places, LimitSettings settings, List<Change> tell) {
        lock.lock();
        try {
            runs.put(run, new RunOnHost(caps, Math.max(1, places), settings));
            applyCaps(tell);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Removes a run from the host: its caps no longer hold, and the blocks it met go with it.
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
     * @param run  the run of the attempt, registered
     * @param tell what the gate decided while it waited
     * @return the admission of the attempt, which holds a place until {@link #release}
     * @throws InterruptedException when the thread is interrupted while it waits; it holds no place then
     * @throws HostBlockedException when the run met its last block of the host, or a block is in force and the
     *                              attempt does not wait it out
     */
    Admission enter(Object run, List<Change> tell) throws InterruptedException {
        lock.lockInterruptibly();
        Waiter me = new Waiter(lock.newCondition());
        waiting.addLast(me);
        try {
            RunOnHost mine = runs.get(run);
            while (true) {
                long now = clock.getAsLong();
                apply(controller.onIdle(now), "time passed: a window ended, or the baseline is measured again", now,
                        null, false, tell);
                if (mine != null && mine.ended()) {
                    throw new HostBlockedException(host, blockWhy, true);
                }
                Block block = decision.block();
                boolean blocked = block != null && block.inForce(now);
                if (blocked && (mine == null || !mine.settings.waitForBlock())) {
                    throw new HostBlockedException(host, blockWhy, false);
                }
                if (waiting.peekFirst() != me || inFlight >= decision.limit()) {
                    me.condition.await();
                    continue;
                }
                long at = startAt(now, blocked ? block.untilNanos() : now);
                if (at - now > 0 && me.condition.awaitNanos(at - now) > 0) {
                    // woken before its start time (a new decision, a place given back): look again at once
                    continue;
                }
                if (at - now > 0) {
                    // its start time came: look again, since the decision may have changed while it waited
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
     * @param run       the run of the attempt
     * @param admission the admission of the attempt
     * @param answer    its answer, or {@code null} when it was given up without one (an interrupt, a failure before
     *                  it was sent)
     * @param tell      what the gate decided
     */
    void release(Object run, Admission admission, Answer answer, List<Change> tell) {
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
                apply(next, answer.why(), now, run, true, tell);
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
     * Whether a failed attempt of a run may be tried again: the run has not met its last block of the host, no block
     * is in force, and the host's retry budget is not spent. A retry that may is counted against the budget.
     *
     * @param run the run
     * @return {@code true} when it may
     */
    boolean retry(Object run) {
        lock.lock();
        try {
            RunOnHost mine = runs.get(run);
            long now = clock.getAsLong();
            if ((mine != null && mine.ended()) || !controller.mayRetry(now)) {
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
                    : new HostState.BlockState(block.why().name(), Duration.ofNanos(block.untilNanos() - now),
                    block.count());
            Duration pause = Duration.ofNanos(Math.max(0, decision.pauseUntilNanos() - now));
            int ended = (int) runs.values().stream().filter(RunOnHost::ended).count();
            return new HostState(host, decision.limit(), inFlight, waiting.size(), decision.spacing(), pause,
                    blocked, runs.size(), ended);
        } finally {
            lock.unlock();
        }
    }

    // the caps of the runs registered now, combined, given to the controller: the lowest at once a run declares, at
    // most the places of the runs together, and the longest spacing
    private void applyCaps(List<Change> tell) {
        Integer atOnce = null;
        Duration spacing = null;
        long places = 0;
        for (RunOnHost run : runs.values()) {
            places += run.places;
            if (run.caps.atOnce() != null) {
                atOnce = atOnce == null ? run.caps.atOnce() : Math.min(atOnce, run.caps.atOnce());
            }
            if (run.caps.minSpacing() != null) {
                spacing = spacing == null || run.caps.minSpacing().compareTo(spacing) > 0 ? run.caps.minSpacing()
                        : spacing;
            }
        }
        if (places > 0) {
            int most = (int) Math.min(Integer.MAX_VALUE, places);
            atOnce = atOnce == null ? most : Math.min(atOnce, most);
        }
        long now = clock.getAsLong();
        apply(controller.onCaps(now, new Caps(atOnce, spacing, null, null)), "the caps of the runs on the host",
                now, null, false, tell);
        signalFirst();
    }

    // takes a decision, and notes what changed for the events: a limit, a pause that starts or grows, a new block,
    // which every run registered counts; the block is the last of the run whose answer made it when it met its last
    private void apply(Decision next, String why, long now, Object teller, boolean answer, List<Change> tell) {
        Decision before = decision;
        decision = next;
        if (next.limit() != before.limit()) {
            tell.add(new Change.Limit(before.limit(), next.limit(), why, answer));
        }
        if (next.pauseUntilNanos() - now > 0 && next.pauseUntilNanos() - before.pauseUntilNanos() > 0) {
            tell.add(new Change.Pause(Duration.ofNanos(next.pauseUntilNanos() - now), why));
        }
        Block block = next.block();
        if (block != null && (before.block() == null || before.block().count() != block.count())) {
            runs.values().forEach(run -> run.blocks++);
            RunOnHost told = teller == null ? null : runs.get(teller);
            tell.add(new Change.Blocked(blockWhy.isEmpty() ? why : blockWhy, told != null && told.ended()));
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
         * @param from   the limit before
         * @param to     the limit now
         * @param why    why
         * @param answer whether the controller changed it from an answer of the host: a cut, or a rise after clean
         *               answers; not when the caps of the runs or the time passing changed it
         */
        record Limit(int from, int to, String why, boolean answer) implements Change {
        }

        /**
         * The host is paused.
         *
         * @param lasts how long from now
         * @param why   why
         */
        record Pause(Duration lasts, String why) implements Change {
        }

        /**
         * The host blocked dc.
         *
         * @param why  why
         * @param last whether the block ends the work on the host of the run it is told to
         */
        record Blocked(String why, boolean last) implements Change {
        }
    }

    // a run registered on the host: its caps, places and settings, and the blocks of the host that started while it was
    private static final class RunOnHost {
        private final Caps caps;
        private final int places;
        private final LimitSettings settings;
        private int blocks;

        RunOnHost(Caps caps, int places, LimitSettings settings) {
            this.caps = caps;
            this.places = places;
            this.settings = settings;
        }

        // whether the run met its last block of the host: its work there has ended
        boolean ended() {
            return blocks >= settings.blocksPerRun();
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
