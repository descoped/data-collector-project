package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.observer.LimitWindow;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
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
 * <p>
 * <b>Its share.</b> When instances of dc share a store of host state, this instance holds a lease on the host's budget
 * ({@link Leases}), and its {@link Share} is a cap of the host at the gate, as the caps of its runs are: the lower at
 * once and the longer spacing. A share of no part holds every attempt until a renewal grants one; the safe share of an
 * instance whose store cannot be reached is one at once ({@link #fallback}). At each renewal the gate reports what it
 * used and wants ({@link #report}), and takes the budget's block: one another instance met pauses it, and one an
 * operator cleared in the store is cleared ({@link #renewed}). While a renewal is on its way no attempt starts past
 * what the gate reported in use, so the share its lease records (the share granted, or what it still had in use when
 * that is more) holds every attempt in flight: a share given up is free for the others only when its places are.
 * <p>
 * <b>Its units.</b> On a shared store the host's budgets of units are shared too ({@link Allotments}): the gate spends
 * only its allotment of each, and an attempt its allotment holds back waits for a renewal of the lease on the host's
 * units, which the registry then asks for within a second, at most the run's {@link LimitSettings#budgetWait()}. While
 * such a renewal is on its way no attempt to a host with a budget starts, so what it reports is all that was spent.
 */
final class Gate {

    private final String host;
    private final Clocks clocks;
    private final Controller controller;
    private final ReentrantLock lock = new ReentrantLock();
    // the host's budgets, under the lock; a count of what changed them, and the count when they were last handed
    private final Spending spending = new Spending();
    private long spendingChanges;
    private long keptSpending;
    // held while what the gate learned is written: the writes of one gate are in the order they were taken
    private final ReentrantLock writing = new ReentrantLock();
    private static final long SECOND = Duration.ofSeconds(1).toNanos();
    // what holds an attempt back when only its allotment does
    private static final String SHARED = "its share of the budgets the instances of dc share";
    // the longest single wait of an attempt, in milliseconds: a hundred years, which it looks again after
    private static final long LONGEST_WAIT_MILLIS = Duration.ofDays(36_500).toMillis();
    private static final long LONGEST_WAIT_NANOS = LONGEST_WAIT_MILLIS * 1_000_000L;
    // the attempts waiting, in the order they came: those that take a place, and those that run under a place of
    // their run (the requests a fetcher makes of its own)
    private final ArrayDeque<Waiter> waiting = new ArrayDeque<>();
    private final ArrayDeque<Waiter> inside = new ArrayDeque<>();
    // the runs that use the host, with their caps, places, settings and the blocks they met
    private final Map<Object, RunOnHost> runs = new IdentityHashMap<>();
    private Decision decision;
    private int inFlight;
    // the attempts let through without a place (the requests a fetcher makes of its own) whose answers are not in: the
    // host is not idle while one is out, so one that ends after its run left the host gives back to this gate, never to
    // one dropped
    private int under;
    private long lastStartNanos;
    private boolean started;
    private long idleSinceNanos;
    // why the block in force came
    private String blockWhy = "";
    // what was last handed to be written, and when; null when nothing was
    private Learned kept;
    private long keptNanos;
    // this instance's share of the host's budget; the most in flight since the last report, and whether the share held
    // an attempt back since; the blocks written to the shared store; when the lease was last renewed or tried
    private Share share = Share.WHOLE;
    private int peak;
    private boolean wanted;
    private int writtenBlocks;
    private long renewedNanos;
    // while a renewal is on its way: no start past what was in flight when it was reported, so what the lease records
    // holds
    private boolean renewing;
    private int frozen;
    // whether this instance took a lease on the host's units, and whether a renewal of it is on its way
    private boolean unitsLeased;
    private boolean unitsRenewing;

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
            // the blocks read are written: a block kept is no new block of this instance
            this.writtenBlocks = kept.blocks();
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
    void register(Object run, HostRules rules, int places, LimitSettings settings, List<Change> tell) {
        lock.lock();
        try {
            runs.put(run, new RunOnHost(rules.caps(), rules.budgets(), Math.max(1, places), settings));
            applyCaps(tell);
            applyBudgets();
            windows(tell);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Changes the caps of a run registered on the host, as a crawl's {@code crawl-delay} does once its
     * {@code robots.txt} is read: the caps of the host become those of the runs with it, and the run keeps its places,
     * its settings and the blocks it met. A run not registered is not registered by it.
     *
     * @param run  the run
     * @param caps its caps now
     * @param tell what the gate decided, to be told outside its lock
     */
    void recap(Object run, Caps caps, List<Change> tell) {
        lock.lock();
        try {
            RunOnHost mine = runs.get(run);
            if (mine == null) {
                return;
            }
            mine.caps = caps;
            applyCaps(tell);
            windows(tell);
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
                applyBudgets();
            }
            windows(tell);
            if (runs.isEmpty() && inFlight == 0 && under == 0) {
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
        return enter(run, Spending.Charge.ONE, tell);
    }

    /**
     * Waits for a place, a start time and the units of the host's budgets the attempt costs, in the order the attempts
     * came. The first in line that the budgets hold back waits for its units to come free, or for the answers in
     * flight to give back what they hold, within the run's {@link LimitSettings#budgetWait()}; when they would come
     * later, or never (its cost is above a budget), the run's work on the host ends.
     *
     * @param run    the run of the attempt, registered
     * @param charge what the attempt costs
     * @param tell   what the gate decided while it waited
     * @return the admission of the attempt, which holds a place until {@link #release}
     * @throws InterruptedException     when the thread is interrupted while it waits; it holds no place then
     * @throws HostBlockedException     when the run met its last block of the host, or a block is in force and the
     *                                  attempt does not wait it out
     * @throws HostBudgetSpentException when the units would not come free within the run's wait, now or before
     */
    Admission enter(Object run, Spending.Charge charge, List<Change> tell) throws InterruptedException {
        return enter(run, charge, true, null, tell);
    }

    /**
     * Waits for a start time and the units of the host's budgets an attempt costs, and for a place when it takes one,
     * within a time or without one. An attempt that takes a place waits in the line of those that do, as
     * {@link #enter(Object, Spending.Charge, List)} says; one that takes none runs under a place another attempt of its
     * run holds at the host (a request a fetcher makes of its own while it fetches that attempt), and waits in a line of
     * its own: for the spacing, a pause, a block it waits out and the units of the budgets, never for a place, the
     * share of an instance or a renewal of the lease on the host's budget, so it never waits for the place it runs
     * under. Within a time, an attempt whose start would come later, or that is still waiting when the time is up,
     * leaves the line holding nothing.
     *
     * @param run    the run of the attempt, registered
     * @param charge what the attempt costs
     * @param place  whether it takes a place
     * @param within the longest it waits, or {@code null} for no bound
     * @param tell   what the gate decided while it waited
     * @return the admission of the attempt, until {@link #release}; {@code null} when it would not start within the
     *         time
     * @throws InterruptedException     when the thread is interrupted while it waits; it holds nothing then
     * @throws HostBlockedException     when the run met its last block of the host, or a block is in force and the
     *                                  attempt does not wait it out
     * @throws HostBudgetSpentException when the units would not come free within the run's wait, now or before
     */
    Admission enter(Object run, Spending.Charge charge, boolean place, Duration within, List<Change> tell)
            throws InterruptedException {
        lock.lockInterruptibly();
        Waiter me = new Waiter(lock.newCondition());
        ArrayDeque<Waiter> line = place ? waiting : inside;
        line.addLast(me);
        long until = within == null ? 0 : clocks.now() + Math.min(Math.max(0, within.toNanos()), LONGEST_WAIT_NANOS);
        try {
            RunOnHost mine = runs.get(run);
            while (true) {
                long now = clocks.now();
                apply(controller.onIdle(now), "time passed: a window ended, or the baseline is measured again", now,
                        null, false, tell);
                windows(tell);
                if (mine != null && mine.ended()) {
                    throw new HostBlockedException(host, blockWhy, true, null);
                }
                if (mine != null && mine.spent != null) {
                    throw new HostBudgetSpentException(host, mine.spent);
                }
                Block block = decision.block();
                boolean blocked = block != null && block.inForce(now);
                if (blocked && (mine == null || !mine.settings.waitForBlock())) {
                    throw new HostBlockedException(host, blockWhy, false, clocks.wallOf(block.untilNanos()));
                }
                if (within != null && now - until >= 0) {
                    return late(line, me);
                }
                boolean first = line.peekFirst() == me;
                boolean busy = place && (share.hold() || inFlight >= decision.limit());
                boolean frozenNow = place && renewing && inFlight >= frozen;
                if (!first || busy || frozenNow || (unitsRenewing && spending.budgeted())) {
                    if (first && busy) {
                        // busy: it could use more than it has, whatever holds it back
                        wanted = true;
                    }
                    if (!await(me, within, until)) {
                        return late(line, me);
                    }
                    continue;
                }
                long at = startAt(now, blocked ? block.untilNanos() : now);
                if (spending.budgeted()) {
                    long wall = wall(now);
                    Spending.Earliest earliest = spending.earliest(wall, charge);
                    long wait = earliest.at() == Long.MAX_VALUE ? Long.MAX_VALUE : earliest.at() - wall;
                    Duration most = mine == null ? LimitSettings.BUDGET_WAIT : mine.settings.budgetWait();
                    if (wait == Long.MAX_VALUE || wait > Spending.millis(most)) {
                        String what = spent(earliest.by());
                        HostBudgetSpentException spent = new HostBudgetSpentException(host, what,
                                wait == Long.MAX_VALUE ? null : Duration.ofMillis(wait));
                        if (mine != null) {
                            mine.spent = spent.getMessage();
                        }
                        tell.add(new Change.BudgetEnded(what));
                        throw spent;
                    }
                    if ((wait > 0 || earliest.answers() || earliest.renewal()) && !me.budgetTold) {
                        // told once for each attempt that waits for its units
                        me.budgetTold = true;
                        boolean allotment = earliest.renewal() && wait <= 0;
                        tell.add(new Change.BudgetWait(allotment ? most : Duration.ofMillis(Math.max(0, wait)),
                                allotment ? SHARED : spent(earliest.by())));
                    }
                    if (earliest.answers() && wait <= 0) {
                        // only the answers in flight hold it back: it waits for one of them to give back its reserve
                        if (!await(me, within, until)) {
                            return late(line, me);
                        }
                        continue;
                    }
                    if (earliest.renewal() && wait <= 0) {
                        // only its allotment holds it back: it waits for a renewal to grant units, within the wait
                        if (me.unitsLeft == Long.MIN_VALUE) {
                            me.unitsLeft = most.toNanos();
                        }
                        if (me.unitsLeft <= 0) {
                            HostBudgetSpentException spent = new HostBudgetSpentException(host, "The host " + host
                                    + ": " + SHARED + " is spent: no renewal granted units within"
                                    + " data.collector.limits.budget-wait, so the run's work on the host has ended");
                            if (mine != null) {
                                mine.spent = spent.getMessage();
                            }
                            tell.add(new Change.BudgetEnded(SHARED));
                            throw spent;
                        }
                        // the time left of the wait, whatever woke it; within a time, no longer than that
                        long waitFor = within == null ? me.unitsLeft : Math.min(me.unitsLeft, until - now);
                        long rest = me.condition.awaitNanos(waitFor);
                        me.unitsLeft -= waitFor - Math.max(0, rest);
                        continue;
                    }
                    if (wait > 0) {
                        // a wait within budget-wait, never one a nanosecond clock cannot add
                        at = later(at, now + Math.min(wait, LONGEST_WAIT_MILLIS) * 1_000_000L);
                    }
                }
                if (at - now > 0) {
                    if (within != null && at - until > 0) {
                        // it would start after its time: it does not wait for it
                        return late(line, me);
                    }
                    // it waits for its start time; woken before it (a new decision, a place given back) or when it
                    // came, it looks again, since the decision may have changed while it waited: the loop reads the
                    // clock anew, so the time the wait had left is not needed
                    long _ = me.condition.awaitNanos(at - now);
                    continue;
                }
                line.removeFirst();
                if (place) {
                    inFlight++;
                    peak = Math.max(peak, inFlight);
                } else {
                    under++;
                }
                lastStartNanos = now;
                started = true;
                Spending.Spend spend = spending.spend(wall(now), charge);
                if (spending.budgeted()) {
                    spendingChanges++;
                }
                signalFirst();
                return new Admission(now, place ? inFlight : Math.max(1, inFlight), decision.generation(), spend,
                        place);
            }
        } catch (InterruptedException | RuntimeException e) {
            if (line.remove(me)) {
                signalFirst();
            }
            throw e;
        } finally {
            lock.unlock();
        }
    }

    // waits for a signal and, within a time, at most until it; false when the time is up: the wait ran out, and the
    // gate's clock (a test's own, which a wait does not move) says so too
    private boolean await(Waiter me, Duration within, long until) throws InterruptedException {
        if (within == null) {
            me.condition.await();
            return true;
        }
        long left = until - clocks.now();
        if (left <= 0) {
            return false;
        }
        return me.condition.awaitNanos(left) > 0 || until - clocks.now() > 0;
    }

    // an attempt that would not start within its time leaves its line holding nothing; the next in line looks again
    private Admission late(ArrayDeque<Waiter> line, Waiter me) {
        line.remove(me);
        signalFirst();
        return null;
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
        release(run, admission, answer, null, tell);
    }

    /**
     * Gives a place back, tells the controller the answer when there is one, and takes in what the answer says of the
     * host's budgets: the units it adds to the attempt's cost, and the source's word on what is left and when a budget
     * renews. On a host with a budget, a {@code Retry-After} longer than the longest pause is the source's word that
     * its quota is spent: it holds every start until then, and the controller reads the answer as no word on how much
     * the host takes at once, so it does not cut.
     *
     * @param run       the run of the attempt
     * @param admission the admission of the attempt
     * @param answer    its answer, or {@code null} when it was given up without one
     * @param reading   what its answer says of the budgets, or {@code null} for nothing
     * @param tell      what the gate decided
     */
    void release(Object run, Admission admission, Answer answer, Reading reading, List<Change> tell) {
        lock.lock();
        long now = clocks.now();
        try {
            if (admission.place()) {
                inFlight--;
            } else {
                under--;
            }
            // the run may have left the host already (a request of a fetcher's own whose wait ended after the fetch
            // returned): what follows asks nothing of the run but finds it gone (runs.get gives null), and the gate is
            // still the registry's, as it is not idle while such a request is out
            Answer told = spent(run, admission, answer, reading, wall(now), tell);
            if (told != null) {
                Block before = decision.block();
                // the latency of a request without a place of its own measures a page's resources, not the host
                Sample sample = new Sample(admission.startNanos(), later(admission.startNanos(), now),
                        told.outcome(), told.retryAfter(), admission.inFlight(), admission.generation(),
                        admission.place());
                Decision next = controller.onSample(now, sample);
                if (next.block() != null && (before == null || before.count() != next.block().count())) {
                    blockWhy = told.why();
                }
                apply(next, told.why(), now, run, true, tell);
            }
        } finally {
            // whatever failed above, the place is given back, and the attempts waiting look again
            try {
                windows(tell);
            } finally {
                if (runs.isEmpty() && inFlight == 0 && under == 0) {
                    idleSinceNanos = now;
                }
                signalFirst();
                lock.unlock();
            }
        }
    }

    // takes in what an answer says of the host's budgets, under the lock: its units, the source's word, and a hold of
    // a Retry-After longer than the longest pause; gives the answer the controller reads, which a hold makes no word on
    // how much the host takes at once
    private Answer spent(Object run, Admission admission, Answer answer, Reading reading, long wall,
                         List<Change> tell) {
        if (spending.budgeted()) {
            spendingChanges++;
        }
        if (answer == null) {
            spending.givenUp(admission.spend());
            return null;
        }
        spending.answered(wall, admission.spend(), reading == null ? 0 : reading.added());
        if (reading != null) {
            for (Word word : reading.words()) {
                spending.said(wall, word.key(), word.left(), word.renews());
            }
        }
        if (spending.budgeted() && answer.outcome() == Outcome.BUSY_TOLD && answer.retryAfter().isPresent()
                && answer.retryAfter().get().compareTo(longestPause(run)) > 0) {
            // bounded by the longest window of the host's budgets, and a day, before any sum: a Retry-After may hold
            // more seconds than a long
            spending.hold(Spending.plus(wall, Spending.millis(answer.retryAfter().get())), wall);
            tell.add(new Change.Held(Duration.ofMillis(Math.max(0, spending.holdUntil() - wall))));
            return Answer.of(Outcome.OTHER, answer.why() + ", the source's quota");
        }
        return answer;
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
     * Whether the host is idle: no run uses it, no attempt is at it (one with a place, or one without that runs under
     * another's), and none has been for the given time.
     *
     * @param idle the time
     * @return {@code true} when it is
     */
    boolean idle(Duration idle) {
        lock.lock();
        try {
            return runs.isEmpty() && inFlight == 0 && under == 0 && waiting.isEmpty() && inside.isEmpty()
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
            Integer shared;
            if (share == Share.WHOLE) {
                shared = null;
            } else {
                shared = share.hold() ? Integer.valueOf(0) : share.atOnce();
            }
            return new HostState(host, decision.limit(), inFlight, waiting.size() + inside.size(), decision.spacing(),
                    pause, blocked, runs.size(), ended, ceiling == Integer.MAX_VALUE ? null : ceiling, false,
                    shared,
                    share.instances(), share.fallback(), budgetStates(now), null);
        } finally {
            lock.unlock();
        }
    }

    // the budgets in force, as the health shows them; under the lock
    private List<HostState.BudgetState> budgetStates(long now) {
        long wall = wall(now);
        List<HostState.BudgetState> states = new ArrayList<>();
        for (Spending.View view : spending.views(wall)) {
            states.add(new HostState.BudgetState(view.key().window(), view.key().fixed(), view.units(), view.spent(),
                    view.left(), view.renews() == null ? null : Duration.ofMillis(Math.max(0, view.renews() - wall)),
                    view.sourceLeft(), view.holdUntil() == null ? null : Duration.ofMillis(view.holdUntil() - wall),
                    view.total(), allotment(view.allot(), wall), null));
        }
        return states;
    }

    // this instance's allotment of a budget, as the health shows it
    private static HostState.Allotment allotment(Spending.Allot allot, long wall) {
        if (allot == null) {
            return null;
        }
        return new HostState.Allotment(allot.granted(), allot.spent(), allot.left(),
                allot.grantedAt() == null ? null : Duration.ofMillis(Math.max(0, wall - allot.grantedAt())),
                allot.until() == null ? null : Duration.ofMillis(Math.max(0, allot.until() - wall)));
    }

    /**
     * Shares the host's budgets of units through allotments, or no longer. Shared, a budget has no units to spend
     * until a renewal grants some.
     *
     * @param on whether they are shared
     */
    void shareUnits(boolean on) {
        lock.lock();
        try {
            if (spending.shared() != on) {
                spending.share(on);
            }
            if (!on) {
                unitsRenewing = false;
            }
            waiting.forEach(waiter -> waiter.condition.signal());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the lease on the host's units is to be renewed with the lease on its budget: its budgets are shared, and
     * a run declares one or the instance holds a lease.
     *
     * @return {@code true} when it is
     */
    boolean unitsDue() {
        lock.lock();
        try {
            return spending.shared() && (spending.budgeted() || unitsLeased);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether this instance took a lease on the host's units, to be given back.
     *
     * @return {@code true} when it did
     */
    boolean unitsLeased() {
        lock.lock();
        try {
            return unitsLeased;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Begins a renewal of the lease on the host's units: what this instance reports of its budgets, after which no
     * attempt to the host starts until the renewal is taken in ({@link #unitsRenewed}) or failed
     * ({@link #unitsFailed}).
     *
     * @return the report
     */
    Spending.Units beginUnits() {
        lock.lock();
        try {
            unitsRenewing = true;
            return spending.units(wall(clocks.now()));
        } finally {
            lock.unlock();
        }
    }

    /**
     * What this instance would report of its budgets now, without beginning a renewal: a lease given back reads it.
     *
     * @return the report
     */
    Spending.Units unitsSnapshot() {
        lock.lock();
        try {
            return spending.units(wall(clocks.now()));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Takes in a renewal of the lease on the host's units: the allotments granted, the count of every instance and a
     * hold of the host.
     *
     * @param reported what was reported
     * @param renewed  the renewal
     */
    void unitsRenewed(Spending.Units reported, Allotments.Renewed renewed) {
        lock.lock();
        try {
            unitsRenewing = false;
            unitsLeased = true;
            spending.allot(reported, renewed.granted(), renewed.counted(), renewed.holdUntil(), renewed.until(),
                    wall(clocks.now()));
            spendingChanges++;
            waiting.forEach(waiter -> waiter.condition.signal());
        } finally {
            lock.unlock();
        }
    }

    /**
     * A renewal of the lease on the host's units failed (the store cannot be reached): the allotments stay as they
     * were, until the lease's end.
     */
    void unitsFailed() {
        lock.lock();
        try {
            unitsRenewing = false;
            waiting.forEach(waiter -> waiter.condition.signal());
        } finally {
            lock.unlock();
        }
    }

    /**
     * The lease on the host's units was given back.
     */
    void unitsReleased() {
        lock.lock();
        try {
            unitsLeased = false;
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
        apply(controller.onCaps(now, share.capped(combined(runs.values().stream().map(RunOnHost::caps).toList(),
                runs.values().stream().map(RunOnHost::places).toList()))), "the caps of the runs on the host", now,
                null, false, tell);
        signalFirst();
    }

    /**
     * Begins a renewal of the lease: what this instance reports of the host ({@link #snapshot()}), after which the
     * counts start again and no attempt starts past those in flight until the renewal is applied ({@link #renewed},
     * {@link #fallback} or {@link #share(Share, List)} ends the freeze), so what the lease records holds.
     *
     * @return the report
     */
    Report beginRenewal() {
        lock.lock();
        try {
            Report report = reported();
            peak = inFlight;
            wanted = false;
            renewing = true;
            frozen = inFlight;
            return report;
        } finally {
            lock.unlock();
        }
    }

    /**
     * What this instance would report of the host now, without beginning a renewal: the most it had in flight at once
     * since the last report, what it wants (as much as it gets when its share held an attempt back), the caps its runs
     * declare, and what its controller learned. Nothing of the gate changes: a lease given back reads it.
     *
     * @return the report
     */
    Report snapshot() {
        lock.lock();
        try {
            return reported();
        } finally {
            lock.unlock();
        }
    }

    // what the gate reports; holds its lock
    private Report reported() {
        int used = Math.max(peak, inFlight);
        Integer wants = wanted || (share.hold() && !waiting.isEmpty()) ? null : used;
        Integer atOnce = null;
        Duration spacing = null;
        for (RunOnHost run : runs.values()) {
            Caps caps = run.caps();
            if (caps.atOnce() != null) {
                atOnce = atOnce == null ? caps.atOnce() : Math.min(atOnce, caps.atOnce());
            }
            long least = caps.leastSpacingNanos();
            if (least > 0 && (spacing == null || least > spacing.toNanos())) {
                spacing = Duration.ofNanos(least);
            }
        }
        Learned learned = controller.learned();
        boolean newBlock = controller.blocked(clocks.now()) && learned.blocks() > writtenBlocks;
        return new Report(used, inFlight, wants, atOnce, spacing, keep(learned, clocks.now()), learned.blocks(),
                newBlock);
    }

    /**
     * What a gate reports at a renewal.
     *
     * @param used     the most in flight at once since the last report
     * @param inFlight the attempts in flight now: no more start until the renewal is applied
     * @param wants    what it could use at once, or {@code null} when its share held an attempt back
     * @param atOnce   the strictest at once its runs declare, or {@code null}
     * @param spacing  the longest spacing its runs declare, or {@code null}
     * @param keep     what its controller learned, and why its block came
     * @param blocks   the blocks of the host its controller counts
     * @param newBlock whether a block it met itself is in force and not yet written
     */
    record Report(int used, int inFlight, Integer wants, Integer atOnce, Duration spacing, Keep keep, int blocks,
                  boolean newBlock) {
    }

    /**
     * Takes in a renewal of the lease: the share granted, the blocks reported are written, and the budget's block is
     * taken: one in force that the controller does not hold pauses the host (another instance met it), and a block
     * the controller holds that was written and is no longer in the budget is cleared (an operator cleared it).
     *
     * @param granted  the share
     * @param budget   the budget's state after the renewal, or {@code null}
     * @param reported the blocks the report counted
     * @param tell     what the gate decided
     */
    void renewed(Share granted, StoredHost budget, int reported, List<Change> tell) {
        lock.lock();
        try {
            long now = clocks.now();
            renewedNanos = now;
            renewing = false;
            writtenBlocks = Math.max(writtenBlocks, reported);
            Instant wall = clocks.wall().instant();
            if (budget != null && budget.blockedAt(wall)) {
                StoredHost.Block stored = budget.block();
                Outcome why = Outcome.REFUSED.name().equals(stored.why()) ? Outcome.REFUSED : Outcome.BLOCKED;
                Controller.Adopted adopted = controller.onBlockedElsewhere(now,
                        new Block(stored.count(), clocks.nanosOf(stored.until()), why));
                if (adopted.adopted()) {
                    writtenBlocks = Math.max(writtenBlocks, stored.count());
                    blockWhy = stored.reason() + ", met by another instance";
                    apply(adopted.decision(), blockWhy, now, null, false, tell);
                }
            } else if (controller.blocked(now) && controller.learned().blocks() <= writtenBlocks) {
                Controller.Cleared cleared = controller.onClear(now);
                decision = cleared.decision();
                blockWhy = "";
                waiting.forEach(waiter -> waiter.condition.signal());
            }
            share = granted;
            applyCaps(tell);
            waiting.forEach(waiter -> waiter.condition.signal());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Falls back to the safe share: the lease could not be renewed (the store cannot be reached). The spacing of the
     * runs' caps is taken as if the instances last seen used it together.
     *
     * @param tell what the gate decided
     * @return {@code true} when the gate was not in its safe share already
     */
    boolean fallback(List<Change> tell) {
        lock.lock();
        try {
            renewedNanos = clocks.now();
            renewing = false;
            signalFirst();
            if (share.fallback()) {
                return false;
            }
            Duration spacing = null;
            for (RunOnHost run : runs.values()) {
                long least = run.caps().leastSpacingNanos();
                if (least > 0 && (spacing == null || least > spacing.toNanos())) {
                    spacing = Duration.ofNanos(least);
                }
            }
            share = Share.fallback(spacing, share.instances());
            applyCaps(tell);
            waiting.forEach(waiter -> waiter.condition.signal());
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the lease is to be renewed now: a lease period after it was last renewed or tried, or a second after
     * when the share holds an attempt that waits.
     *
     * @param lease the lease period, in nanoseconds
     * @return {@code true} when it is
     */
    boolean leaseDue(long lease) {
        lock.lock();
        try {
            long since = clocks.now() - renewedNanos;
            // a request of a fetcher's own, which runs under a place, waits for units, never for the share
            boolean held = share.hold() && !waiting.isEmpty()
                    || spending.unitsWanted() && !(waiting.isEmpty() && inside.isEmpty());
            return since >= lease || (held && since >= Math.min(lease, SECOND));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Gives the gate a share, as a store that is no longer shared gives the whole budget.
     *
     * @param granted the share
     * @param tell    what the gate decided
     */
    void share(Share granted, List<Change> tell) {
        lock.lock();
        try {
            share = granted;
            renewing = false;
            applyCaps(tell);
            waiting.forEach(waiter -> waiter.condition.signal());
        } finally {
            lock.unlock();
        }
    }

    /**
     * This instance's share of the host's budget.
     *
     * @return the share
     */
    Share share() {
        lock.lock();
        try {
            return share;
        } finally {
            lock.unlock();
        }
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
     * Ends the block in force now, as its cool-down would: the next attempt probes the host at 1 at once; and a hold of
     * the host's budgets (a long {@code Retry-After}), so the next attempt probes whether the quota is spent. Every
     * attempt waiting looks again.
     * <p>
     * An operator's action ({@code DELETE /limits/<host>}), which {@link HostLimiters#clearBlock} logs at INFO: it tells
     * the runs on the host nothing, as a block that lifts after its cool-down tells them nothing. No engine event is
     * told, and no run's count of the blocks it met changes, so a run whose work on the host its blocks ended stays
     * ended.
     *
     * @return {@code true} when a block or a hold was in force
     */
    boolean clearBlock() {
        lock.lock();
        try {
            Controller.Cleared cleared = controller.onClear(clocks.now());
            decision = cleared.decision();
            boolean held = spending.clearHold(wall(clocks.now()));
            if (held) {
                spendingChanges++;
            }
            if (cleared.cleared()) {
                blockWhy = "";
            }
            if (cleared.cleared() || held) {
                waiting.forEach(waiter -> waiter.condition.signal());
            }
            return cleared.cleared() || held;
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
            boolean changed = learned.differsFrom(kept) || keptSpending != spendingChanges;
            if (!atOnce && (!changed || (kept != null && now - keptNanos < every))) {
                return null;
            }
            kept = learned;
            keptNanos = now;
            keptSpending = spendingChanges;
            return keep(learned, now);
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
     * What a gate hands to be written: what its controller learned, why its block came, and what was spent of the
     * host's budgets.
     *
     * @param learned   what was learned
     * @param why       why the block in force came, or empty
     * @param spent     the units that count in each budget's window, and the source's word
     * @param holdUntil until when a hold stops every start, in milliseconds since the epoch, or
     *                  {@link Long#MIN_VALUE} for none
     */
    record Keep(Learned learned, String why, List<Spending.Kept> spent, long holdUntil) {

        /**
         * What a gate with nothing of a budget hands.
         *
         * @param learned what was learned
         * @param why     why the block in force came, or empty
         */
        Keep(Learned learned, String why) {
            this(learned, why, List.of(), Long.MIN_VALUE);
        }
    }

    // what is handed to be written, under the lock
    private Keep keep(Learned learned, long now) {
        long wall = wall(now);
        long hold = spending.holdUntil();
        return new Keep(learned, blockWhy, spending.kept(wall), hold > wall ? hold : Long.MIN_VALUE);
    }

    /**
     * Takes back what a store kept of the host's budgets: the units spent, the source's word and a hold. Called once,
     * as the gate is made, before any run is registered.
     *
     * @param spent     the windows kept
     * @param holdUntil until when a hold stops every start, in milliseconds since the epoch, or
     *                  {@link Long#MIN_VALUE}
     */
    void restore(List<Spending.Kept> spent, long holdUntil) {
        lock.lock();
        try {
            spending.restore(spent, holdUntil, wall(clocks.now()));
            keptSpending = spendingChanges;
        } finally {
            lock.unlock();
        }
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

    // notes the windows the controller ended for the events, on a path that has a run to tell them to (an attempt, its
    // answer, a run that joins or leaves); a renewal has none, and leaves them in the controller, told with the next
    private void windows(List<Change> tell) {
        for (Controller.WindowEnded ended : controller.windowsEnded()) {
            tell.add(new Change.Window(new LimitWindow(ended.limit(), ended.next(), ended.answers(), ended.inUse(),
                    nanos(ended.p50Nanos()), nanos(ended.p90Nanos()), nanos(ended.baselineNanos()),
                    switch (ended.latency()) {
                        case NORMAL -> LimitWindow.Latency.NORMAL;
                        case HOLD -> LimitWindow.Latency.HOLD;
                        case CUT -> LimitWindow.Latency.CUT;
                    }, ended.measuring(), Duration.ofNanos(ended.lastedNanos()),
                    Duration.ofNanos(ended.spacingNanos()))));
        }
    }

    // a time the controller measured, or null for none (-1)
    private static Duration nanos(long nanos) {
        return nanos < 0 ? null : Duration.ofNanos(nanos);
    }

    // the first of each line looks again
    private void signalFirst() {
        Waiter first = waiting.peekFirst();
        if (first != null) {
            first.condition.signal();
        }
        Waiter under = inside.peekFirst();
        if (under != null) {
            under.condition.signal();
        }
    }

    /**
     * An attempt let through the gate: when it started, the attempts in flight then, itself included (or the place it
     * runs under), the generation of the decision in force, and whether it holds a place.
     *
     * @param startNanos when it started
     * @param inFlight   the attempts in flight then
     * @param generation the generation then
     * @param spend      what it spent of the host's budgets
     * @param place      whether it holds a place, which {@link #release} gives back
     */
    record Admission(long startNanos, int inFlight, long generation, Spending.Spend spend, boolean place) {
    }

    /**
     * What an answer says of the host's budgets.
     *
     * @param added the units it adds to the attempt's cost, or below zero for units it gives back
     * @param words the source's word on its budgets
     */
    record Reading(long added, List<Word> words) {

        /**
         * Checks the reading.
         *
         * @throws NullPointerException when the words are {@code null}
         */
        Reading {
            words = List.copyOf(words);
        }
    }

    /**
     * The source's word on one budget.
     *
     * @param key    the budget's window
     * @param left   what it says is left, or {@code null}
     * @param renews when it says the budget renews, in milliseconds since the epoch, or {@code null}
     */
    record Word(Spending.Key key, Long left, Long renews) {
    }

    // the budgets of the runs registered now, combined: of two of one window, the lower
    private void applyBudgets() {
        Map<Spending.Key, Long> units = new LinkedHashMap<>();
        for (RunOnHost run : runs.values()) {
            for (UnitBudget budget : run.budgets) {
                units.merge(new Spending.Key(budget.window(), budget.fixed()), (long) budget.units(), Math::min);
            }
        }
        spending.rules(units, wall(clocks.now()));
        signalFirst();
    }

    /**
     * Whether a run declares a budget of the host now.
     *
     * @return {@code true} when one does
     */
    boolean budgeted() {
        lock.lock();
        try {
            return spending.budgeted();
        } finally {
            lock.unlock();
        }
    }

    /**
     * The time now on the limiter's wall clock, as the gate's budgets count it.
     *
     * @return the time
     */
    Instant wallNow() {
        return clocks.wallOf(clocks.now());
    }

    // a monotonic time on the wall clock, in milliseconds since the epoch
    private long wall(long now) {
        return clocks.wallOf(now).toEpochMilli();
    }

    // the longest pause a Retry-After gives, by the settings of the run, or dc's
    private Duration longestPause(Object run) {
        RunOnHost mine = runs.get(run);
        return (mine == null ? Defaults.STANDARD : mine.settings.defaults()).cuts().retryAfterMax();
    }

    // what is spent, in words: the budget that holds an attempt back, or the source's quota a Retry-After told
    private static String spent(Spending.Key by) {
        if (by == null) {
            return "its quota, which a Retry-After told,";
        }
        return "its budget per " + by.window().toString().substring(2).toLowerCase(java.util.Locale.ROOT)
                + (by.fixed() ? " fixed" : "");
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

        /**
         * A window of the controller ended.
         *
         * @param window what it saw and decided
         */
        record Window(LimitWindow window) implements Change {
        }

        /**
         * The host's budgets are held: the source said, with a {@code Retry-After} past the longest pause, that its
         * quota is spent. What the gate keeps is written at once.
         *
         * @param lasts how long from now
         */
        record Held(Duration lasts) implements Change {
        }

        /**
         * An attempt waits for the units of a budget of the host to come free.
         *
         * @param upTo how long it waits at most, as the budget says now; zero when it waits for the answers in flight
         * @param what the budget, in words
         */
        record BudgetWait(Duration upTo, String what) implements Change {
        }

        /**
         * The run's work on the host ended: its units of a budget would not come free in time.
         *
         * @param what what is spent, in words
         */
        record BudgetEnded(String what) implements Change {
        }
    }

    // a run registered on the host: its caps, places and settings, and the blocks of the host that started while it was
    private static final class RunOnHost {
        // under the gate's lock: a crawl's crawl-delay changes them
        private Caps caps;
        private final List<UnitBudget> budgets;
        private final int places;
        private final LimitSettings settings;
        private int blocks;
        // why a budget ended the run's work on the host, the message that said so; null while it has not
        private String spent;

        RunOnHost(Caps caps, List<UnitBudget> budgets, int places, LimitSettings settings) {
            this.caps = caps;
            this.budgets = budgets;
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
        // whether its wait for the units of a budget was told; what is left of its wait for an allotment, in
        // nanoseconds, or MIN_VALUE before it waits for one
        private boolean budgetTold;
        private long unitsLeft = Long.MIN_VALUE;

        Waiter(Condition condition) {
            this.condition = condition;
        }
    }
}
