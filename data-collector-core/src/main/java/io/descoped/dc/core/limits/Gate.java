package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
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
 * run declared never binds a later run. Where the controller starts (the {@code start with} of the first run, or what
 * it declares at once, or its places) holds only when the gate is made. The retry budget allows, on top of its share,
 * as many retries as the runs registered have places together.
 * <p>
 * <b>Blocks.</b> Every block of the host lifts after its cool-down; the gate counts, for each run registered, the
 * blocks that started while it was. A run that met {@link LimitSettings#blocksPerRun()} of them has ended its work on
 * the host: each of its attempts there fails at once, while other runs, and runs that start later, probe the host
 * after the cool-down.
 * <p>
 * <b>What it keeps.</b> A gate made for a host a store of host state keeps something of starts where that left off
 * (its {@link Learned}); a block kept still holds. The gate hands what its controller learned to the registry that
 * writes it ({@link #toKeep}), under its lock, and the registry writes it outside that lock, one write of a gate at a
 * time ({@link #writing()}), in the order they were taken.
 */
final class Gate {

    private final String host;
    private final Clocks clocks;
    private final Controller controller;
    private final ReentrantLock lock = new ReentrantLock();
    // held while what the gate learned is written: the writes of one gate are in the order they were taken
    private final ReentrantLock writing = new ReentrantLock();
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
    // what was last handed to be written, and when; null when nothing was
    private Learned kept;
    private long keptNanos;

    /**
     * A gate with nothing kept of its host, as the run that reaches it first starts it.
     *
     * @param host     the host
     * @param rules    what the first run's text says of the host
     * @param places   the places of the first run ({@code data.collector.worker.threads})
     * @param settings the settings of the first run
     * @param random   the random the jitter is drawn from
     * @param clocks   the clocks
     */
    Gate(String host, HostRules rules, int places, LimitSettings settings, RandomGenerator random, Clocks clocks) {
        this(host, rules, places, settings, random, clocks, null, "");
    }

    /**
     * A gate. When a store keeps something of the host, its controller is made again from that, where it was, and a
     * block kept holds until its time; else it is the controller of the run that reaches the host first: a text that
     * says {@code start with n at once} starts there in slow start, and learns up to the caps; one that declares
     * {@code at most n at once} starts at n and only cuts and recovers; one that says neither starts at the run's
     * places. Each is only a start: the caps of the runs registered bound it from then.
     *
     * @param host     the host
     * @param rules    what the first run's text says of the host
     * @param places   the places of the first run ({@code data.collector.worker.threads})
     * @param settings the settings of the first run
     * @param random   the random the jitter is drawn from
     * @param clocks   the clocks
     * @param learned  what a store keeps of the host, on the gate's clock, or {@code null}
     * @param why      why the block kept came, in dc's words, or empty
     */
    Gate(String host, HostRules rules, int places, LimitSettings settings, RandomGenerator random, Clocks clocks,
         Learned learned, String why) {
        this.host = host;
        this.clocks = clocks;
        long now = clocks.now();
        Defaults defaults = settings.defaults();
        Caps caps = rules.caps();
        if (learned != null) {
            this.controller = Controller.restored(learned, caps, defaults, random, now);
            this.blockWhy = why;
            // what was read is what is kept: it is written again only when it changes
            this.kept = controller.learned();
            this.keptNanos = now;
        } else if (rules.startWith() != null) {
            this.controller = Controller.startingWith(rules.start(places), caps, defaults, random, now);
        } else if (caps.atOnce() != null) {
            this.controller = Controller.declared(caps, defaults, random, now);
        } else {
            this.controller = Controller.startingAt(rules.start(places), caps, defaults, random, now);
        }
        this.decision = controller.onIdle(now);
        this.idleSinceNanos = now;
    }

    String host() {
        return host;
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
                idleSinceNanos = clocks.now();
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
                long now = clocks.now();
                apply(controller.onIdle(now), "time passed: a window ended, or the baseline is measured again", now,
                        null, false, tell);
                if (mine != null && mine.ended()) {
                    throw new HostBlockedException(host, blockWhy, true, null);
                }
                Block block = decision.block();
                boolean blocked = block != null && block.inForce(now);
                if (blocked && (mine == null || !mine.settings.waitForBlock())) {
                    throw new HostBlockedException(host, blockWhy, false, clocks.wallOf(block.untilNanos()));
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
            long now = clocks.now();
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
            long now = clocks.now();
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
                    && clocks.now() - idleSinceNanos >= idle.toNanos();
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
            long now = clocks.now();
            Block block = decision.block();
            HostState.BlockState blocked = block == null || !block.inForce(now) ? null
                    : new HostState.BlockState(block.why().name(), Duration.ofNanos(block.untilNanos() - now),
                    block.count());
            Duration pause = Duration.ofNanos(Math.max(0, decision.pauseUntilNanos() - now));
            int ended = (int) runs.values().stream().filter(RunOnHost::ended).count();
            int ceiling = controller.ceiling();
            return new HostState(host, decision.limit(), inFlight, waiting.size(), decision.spacing(), pause,
                    blocked, runs.size(), ended, ceiling == Integer.MAX_VALUE ? null : ceiling, false);
        } finally {
            lock.unlock();
        }
    }

    // the caps of the runs registered now, combined, given to the controller, and the retries their places allow on
    // top of the retry budget's share
    private void applyCaps(List<Change> tell) {
        long now = clocks.now();
        controller.onRetryAllowance((int) Math.min(Integer.MAX_VALUE, places(runs.values().stream()
                .map(RunOnHost::places).toList())));
        apply(controller.onCaps(now, combined(runs.values().stream().map(RunOnHost::caps).toList(),
                runs.values().stream().map(RunOnHost::places).toList())), "the caps of the runs on the host", now,
                null, false, tell);
        signalFirst();
    }

    // the caps of runs, combined: the lowest at once a run declares, at most the places of the runs together, and the
    // longest spacing
    static Caps combined(List<Caps> caps, List<Integer> places) {
        Integer atOnce = null;
        Duration spacing = null;
        for (Caps one : caps) {
            if (one.atOnce() != null) {
                atOnce = atOnce == null ? one.atOnce() : Math.min(atOnce, one.atOnce());
            }
            if (one.minSpacing() != null) {
                spacing = spacing == null || one.minSpacing().compareTo(spacing) > 0 ? one.minSpacing() : spacing;
            }
        }
        long total = places(places);
        if (total > 0) {
            int most = (int) Math.min(Integer.MAX_VALUE, total);
            atOnce = atOnce == null ? most : Math.min(atOnce, most);
        }
        return new Caps(atOnce, spacing, null, null);
    }

    private static long places(List<Integer> places) {
        return places.stream().mapToLong(Integer::longValue).sum();
    }

    /**
     * Ends the block in force now, as its cool-down would: the next attempt probes the host at 1 at once. Every
     * attempt waiting looks again.
     * <p>
     * An operator's action ({@code DELETE /limits/<host>}), which {@link HostLimiters#clearBlock} logs at INFO: it tells
     * the runs on the host nothing, as a block that lifts after its cool-down tells them nothing. No engine event is
     * told, and no run's count of the blocks it met changes, so a run whose work on the host its blocks ended stays
     * ended.
     *
     * @return {@code true} when a block was in force
     */
    boolean clearBlock() {
        lock.lock();
        try {
            Controller.Cleared cleared = controller.onClear(clocks.now());
            decision = cleared.decision();
            if (cleared.cleared()) {
                blockWhy = "";
                waiting.forEach(waiter -> waiter.condition.signal());
            }
            return cleared.cleared();
        } finally {
            lock.unlock();
        }
    }

    /**
     * What the controller learned of the host, to be written by the registry, when it is to be written: at once when
     * {@code now} is asked for (a block, its clear, a gate dropped), else when it changed since it was last handed and
     * that was at least {@code every} ago (or never). What it hands is noted as kept.
     *
     * @param atOnce whether it is to be written now, whatever changed
     * @param every  the least time between two writes that are not at once, in nanoseconds
     * @return what to write, or {@code null} for nothing
     */
    Keep toKeep(boolean atOnce, long every) {
        lock.lock();
        try {
            long now = clocks.now();
            Learned learned = controller.learned();
            if (!atOnce && (!learned.differsFrom(kept) || (kept != null && now - keptNanos < every))) {
                return null;
            }
            kept = learned;
            keptNanos = now;
            return new Keep(learned, blockWhy);
        } finally {
            lock.unlock();
        }
    }

    /**
     * The lock held while what the gate learned is written.
     *
     * @return the lock
     */
    ReentrantLock writing() {
        return writing;
    }

    /**
     * What a gate hands to be written: what its controller learned, and why its block came.
     *
     * @param learned what was learned
     * @param why     why the block in force came, or empty
     */
    record Keep(Learned learned, String why) {
    }

    /**
     * The caps that would hold for the host if a run with these caps and places joined it now, with the runs
     * registered.
     *
     * @param caps   the caps of the run
     * @param places its places
     * @return the caps combined
     */
    Caps combinedWith(Caps caps, int places) {
        lock.lock();
        try {
            List<Caps> all = new ArrayList<>(runs.values().stream().map(RunOnHost::caps).toList());
            List<Integer> counts = new ArrayList<>(runs.values().stream().map(RunOnHost::places).toList());
            all.add(caps);
            counts.add(Math.max(1, places));
            return combined(all, counts);
        } finally {
            lock.unlock();
        }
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

        Caps caps() {
            return caps;
        }

        int places() {
            return places;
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
