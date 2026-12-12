package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * The decisions of the limiter for one host (one budget key): how many attempts at once, the spacing between two
 * starts, a pause and a block. A pure state machine: it is told each answer ({@link #onSample}) and that time passed
 * ({@link #onIdle}), with the time as a value, and answers with a {@link Decision}, clamped to the {@link Caps}. Not
 * safe for threads: the gate that owns it calls it under its lock.
 * <p>
 * <b>How many at once (L).</b> Slow start (RFC 5681): L doubles after each clean window, until the first window that
 * is not clean or the ceiling; {@code ssthresh} is set there, and from then L grows by 1 per clean window (additive
 * increase). A window is the answers to attempts sent since the last cut, from its start until it has L answers
 * (bounded by {@link Defaults.Windows}) or has lasted its longest. It is clean when none of its answers was bad and
 * its latency is {@link Latency#NORMAL}, and L grows only when at least L/2 attempts were in flight at once in it: a
 * limit that is not used does not grow.
 * <p>
 * <b>Cuts.</b> {@link Outcome#BUSY} cuts L by {@link Defaults.Cuts#busy()}, {@link Outcome#BUSY_TOLD} by
 * {@link Defaults.Cuts#busyTold()} and pauses the host until its {@code Retry-After} (bounded), and a window whose
 * latency is {@link Latency#CUT} by {@link Defaults.Cuts#slow()}; every cut rounds down, to at least 1. A cut starts a
 * new window and a new generation: an answer to an attempt sent before it (an older {@link Sample#generationWhenSent()})
 * reports the load before the cut and never cuts again. So a window cuts at most once, and by the strongest of its
 * answers: a stronger answer of the generation that cut, coming later, makes that one cut stronger (from the L it
 * cut), it does not cut again. A {@code Retry-After} is obeyed whatever generation its answer is: the host's word on
 * when to come back holds for every attempt, so an older answer still pauses the host, it only does not cut.
 * <p>
 * <b>Blocks.</b> {@link Outcome#BLOCKED}, or the {@link Defaults.Blocks#refusals()}-th {@link Outcome#REFUSED} in one
 * window on a host that answered OK before, is a block: no start until its cool-down ends, then L = 1 in slow start;
 * the ceiling of the host becomes half the L at the block, and rises again only after
 * {@link Defaults.Blocks#forget()} without a block. Every block lifts after its cool-down: how many blocks end the work
 * of a run on the host is a fact about the run, which the gate counts. An answer to an attempt sent before the last
 * block is not a block again.
 * <p>
 * <b>What it keeps.</b> What it learned of the host ({@link #learned()}: the limit, {@code ssthresh}, the ceiling, the
 * baseline, a block in force, when the host last blocked dc) outlives it in a store of host state, and a controller is
 * made again from it ({@link #restored}) where it was.
 * <p>
 * <b>The drip.</b> Starts are spaced by {@code max(crawl-delay, the declared spacing, median latency / L)} (Little's
 * law, as Scrapy's AutoThrottle does), spread by the jitter either way, and never under the caps' spacing.
 * <p>
 * <b>The baseline</b> is the lowest median latency of the windows of the last {@link Defaults.Baselines#span()}. A
 * window whose median is at most the baseline refreshes it; when it has not been refreshed for
 * {@link Defaults.Baselines#remeasureAfter()}, it is measured again (BBR's ProbeRTT): the decision's limit is at most
 * {@link Defaults.Baselines#remeasureAt()} until {@link Defaults.Windows#least()} OK answers to attempts sent with at
 * most that many in flight are in, and their median replaces the baseline. So the baseline is the host's own latency,
 * not the queue dc makes there; it follows a host that got slower for good, and is not stuck on one quick answer. A
 * window that ends while it is measured, and the first window after (the climb back to L), do not grow L: their
 * answers were sent with fewer than L in flight, and show nothing of the load at L.
 * <p>
 * <b>Answers not timed.</b> A request that runs under the place of another attempt (a script of a page a browser
 * renders, {@link Sample#timed()} {@code false}) is told by its outcome alone: a pause, a cut, a refusal and a block
 * count as any answer's do, but an OK answer enters no window and no measure of the baseline, since its latency is
 * that of a page's small resources, which would make the attempts that hold places look slow and cut L.
 * <p>
 * <b>The retry budget</b>: in the last {@link Defaults.Retries#span()}, at most {@link Defaults.Retries#ratio()} of
 * the host's answers plus the larger of {@link Defaults.Retries#extra()} and the places of the runs on the host
 * ({@link #onRetryAllowance}) retries (Google SRE).
 */
public final class Controller {

    /**
     * How L grows.
     */
    enum Phase {
        /**
         * Doubled per clean window.
         */
        SLOW_START,
        /**
         * One more per clean window.
         */
        AVOIDANCE
    }

    // no bound: a ceiling or ssthresh not known
    private static final int NONE = Integer.MAX_VALUE;
    // the factor of a block's cut, stronger than any other: no later answer makes it stronger
    private static final double BLOCK = 0;
    private static final double MEDIAN = 0.5;
    private static final double P90 = 0.9;
    // the buckets of the retry budget's span: seconds of 2 minutes
    private static final int RETRY_BUCKETS = 120;
    // the windows ended and not yet taken that are kept: the oldest goes first
    private static final int ENDED_KEPT = 16;

    private final Defaults defaults;
    private final RandomGenerator random;
    private Caps caps;

    private int limit;
    private int ssthresh;
    private Phase phase;
    // the most at once in the run: from the starting point, then half the L at a block
    private int ceiling;
    private long generation;

    // the last cut: the L it cut from, its factor and the generation of the answers that made it; -1 for none
    private int cutFrom;
    private double cutFactor;
    private long cutGeneration = -1;

    private Window window;
    private final Baseline baseline;
    // the median latency of the last window that had one, in nanoseconds; 0 before the first
    private long medianNanos;
    // when the baseline was last refreshed, and whether it is measured again: the latencies of the measure so far
    private long refreshedNanos;
    private boolean remeasuring;
    // whether the window is the first after a measure: the climb back to L
    private boolean settling;
    private final long[] measure;
    private int measured;

    private long pauseUntilNanos;

    private int blocks;
    // the block in force, or null
    private Block block;
    // when the host last blocked dc, which counts only when it ever did: the ceiling rises again after the forget time
    private long lastBlockNanos;
    private boolean blockedOnce;
    // the generation the last block started; an answer to an attempt sent before it is not a block again
    private long blockGeneration;
    // whether the host answered OK, which a refusal needs to count
    private boolean answered;

    private final SlidingCount answers;
    private final SlidingCount retries;
    // the retries on top of the budget's share that the places of the runs on the host allow
    private int allowance;
    // the windows that ended and were not yet taken, for the events: what was seen, never what decides; those that
    // ended since the last decision wait for its spacing
    private final ArrayDeque<WindowEnded> ended = new ArrayDeque<>();
    private final List<WindowEnded> unspaced = new ArrayList<>(2);

    private Controller(int start, int ssthresh, Phase phase, int ceiling, Caps caps, Defaults defaults,
                       RandomGenerator random, long now) {
        this.caps = Objects.requireNonNull(caps, "caps");
        this.defaults = Objects.requireNonNull(defaults, "defaults");
        this.random = Objects.requireNonNull(random, "random");
        this.ceiling = ceiling;
        this.limit = clamp(start);
        this.ssthresh = ssthresh;
        this.phase = phase;
        this.window = newWindow(now);
        this.baseline = new Baseline(defaults.baselines().span().toNanos());
        this.refreshedNanos = now;
        this.measure = new long[defaults.windows().least()];
        this.pauseUntilNanos = now;
        long retrySpan = defaults.retries().span().toNanos();
        this.answers = new SlidingCount(retrySpan, RETRY_BUCKETS, now);
        this.retries = new SlidingCount(retrySpan, RETRY_BUCKETS, now);
    }

    /**
     * A controller that learns the host from 1 at once, in slow start: a crawl, or an API source that declares no
     * {@code at most n at once} and is to learn its host.
     *
     * @param caps     the caps of the host
     * @param defaults the constants
     * @param random   the random the jitter is drawn from
     * @param now      the time
     * @return the controller
     */
    public static Controller probing(Caps caps, Defaults defaults, RandomGenerator random, long now) {
        return new Controller(1, NONE, Phase.SLOW_START, NONE, caps, defaults, random, now);
    }

    /**
     * A controller that learns the host from a given start, in slow start: a source that says where the host starts
     * ({@code start with n at once}). L doubles after each clean window, up to the caps.
     *
     * @param start    the L to start at
     * @param caps     the caps of the host
     * @param defaults the constants
     * @param random   the random the jitter is drawn from
     * @param now      the time
     * @return the controller
     * @throws IllegalArgumentException when the start is under 1
     */
    public static Controller startingWith(int start, Caps caps, Defaults defaults, RandomGenerator random, long now) {
        if (start < 1) {
            throw new IllegalArgumentException("A limit starts at 1 or more, not " + start);
        }
        return new Controller(start, NONE, Phase.SLOW_START, NONE, caps, defaults, random, now);
    }

    /**
     * A controller that starts at what the source declares ({@code at most n at once}, the API owner's word): it
     * only cuts, and recovers to it.
     *
     * @param caps     the caps of the host, with {@link Caps#atOnce()}
     * @param defaults the constants
     * @param random   the random the jitter is drawn from
     * @param now      the time
     * @return the controller
     * @throws IllegalArgumentException when the caps declare nothing at once
     */
    public static Controller declared(Caps caps, Defaults defaults, RandomGenerator random, long now) {
        if (caps.atOnce() == null) {
            throw new IllegalArgumentException("A source that declares no 'at most n at once' starts elsewhere");
        }
        return new Controller(caps.atOnce(), caps.atOnce(), Phase.AVOIDANCE, NONE, caps, defaults, random, now);
    }

    /**
     * A controller that starts at a number (an API source that declares nothing runs at the run's threads, as before
     * the limiter): it cuts on the first bad signal, and grows back within the caps. The start is no ceiling: what
     * bounds L is the caps, which the runs on the host give, and the ceiling of a block.
     *
     * @param start    the L to start at
     * @param caps     the caps of the host
     * @param defaults the constants
     * @param random   the random the jitter is drawn from
     * @param now      the time
     * @return the controller
     * @throws IllegalArgumentException when the start is under 1
     */
    public static Controller startingAt(int start, Caps caps, Defaults defaults, RandomGenerator random, long now) {
        if (start < 1) {
            throw new IllegalArgumentException("A limit starts at 1 or more, not " + start);
        }
        return new Controller(start, start, Phase.AVOIDANCE, NONE, caps, defaults, random, now);
    }

    /**
     * A controller made again from what one learned of its host, where it was: its limit (within the caps and the
     * ceiling), {@code ssthresh} and the ceiling, in slow start while the limit is under {@code ssthresh}, its baseline,
     * and the block in force, which holds until its time. The windows, the pause and the counts of a run start anew.
     *
     * @param learned  what was learned, on this controller's clock
     * @param caps     the caps of the host
     * @param defaults the constants
     * @param random   the random the jitter is drawn from
     * @param now      the time
     * @return the controller
     * @throws IllegalArgumentException when the limit learned is under 1
     */
    static Controller restored(Learned learned, Caps caps, Defaults defaults, RandomGenerator random, long now) {
        if (learned.limit() < 1) {
            throw new IllegalArgumentException("A limit starts at 1 or more, not " + learned.limit());
        }
        Phase phase = learned.ssthresh() != NONE && learned.limit() >= learned.ssthresh() ? Phase.AVOIDANCE
                : Phase.SLOW_START;
        Controller controller = new Controller(learned.limit(), learned.ssthresh(), phase,
                Math.max(1, learned.ceiling()), caps, defaults, random, now);
        if (learned.baselineNanos() >= 0) {
            controller.baseline.add(now, learned.baselineNanos());
        }
        controller.blocks = Math.max(0, learned.blocks());
        controller.blockedOnce = learned.blocked();
        controller.lastBlockNanos = learned.lastBlockNanos();
        if (learned.block() != null && learned.block().inForce(now)) {
            controller.block = learned.block();
            controller.blocks = Math.max(controller.blocks, learned.block().count());
        }
        controller.advance(now);
        return controller;
    }

    /**
     * What the controller learned of its host, as a store keeps it.
     *
     * @return the state
     */
    Learned learned() {
        return new Learned(limit, ssthresh, ceiling, baseline.last(), block, blocks, lastBlockNanos, blockedOnce);
    }

    /**
     * Takes in one answer of the host.
     *
     * @param now    the time
     * @param sample the answer
     * @return the decision from now on
     * @throws IllegalArgumentException when the sample carries a generation that was not given yet
     */
    public Decision onSample(long now, Sample sample) {
        if (sample.generationWhenSent() > generation) {
            throw new IllegalArgumentException("A sample of generation " + sample.generationWhenSent()
                    + ", which was not given yet: the last is " + generation);
        }
        advance(now);
        answers.add(now);
        boolean fresh = sample.generationWhenSent() == generation;
        boolean mayBlock = sample.generationWhenSent() >= blockGeneration;
        switch (sample.outcome()) {
            case OK -> ok(now, sample, fresh);
            case BUSY_TOLD -> {
                pause(now, sample.retryAfter().orElse(Duration.ZERO));
                busy(now, sample, fresh, defaults.cuts().busyTold());
            }
            case BUSY -> busy(now, sample, fresh, defaults.cuts().busy());
            case REFUSED -> refused(now, sample, fresh, mayBlock);
            case BLOCKED -> {
                if (mayBlock) {
                    block(now, Outcome.BLOCKED);
                }
            }
            case OTHER -> {
                // the request's fault, not the host's word on dc
            }
        }
        if (window.full()) {
            endWindow(now);
        }
        return decide(now);
    }

    /**
     * Takes in that time passed without an answer: a window may end by its time, a block or a pause may end.
     *
     * @param now the time
     * @return the decision from now on
     */
    public Decision onIdle(long now) {
        advance(now);
        return decide(now);
    }

    /**
     * Takes in new caps for the host (a task that names it started or ended): L is clamped to them at once.
     *
     * @param now  the time
     * @param caps the caps
     * @return the decision from now on
     */
    public Decision onCaps(long now, Caps caps) {
        this.caps = Objects.requireNonNull(caps, "caps");
        advance(now);
        limit = clamp(limit);
        return decide(now);
    }

    /**
     * Whether a failed attempt may be tried again: no block is in force, and the host's retry budget is not spent.
     *
     * @param now the time
     * @return {@code true} when it may
     */
    public boolean mayRetry(long now) {
        if (block != null && block.inForce(now)) {
            return false;
        }
        Defaults.Retries budget = defaults.retries();
        return retries.count(now) < (int) (budget.ratio() * answers.count(now)) + Math.max(budget.extra(), allowance);
    }

    /**
     * Takes in the retries the budget allows on top of its share from now: the places of the runs on the host, so
     * that a burst of failures of every attempt they send at once may each be tried again once. The budget's own
     * {@link Defaults.Retries#extra()} holds when it is larger.
     *
     * @param places the places of the runs on the host now, 0 or more
     */
    public void onRetryAllowance(int places) {
        allowance = Math.max(0, places);
    }

    /**
     * Ends the block in force now, as its cool-down would (an operator cleared it): the next attempt probes the host
     * at 1 at once, and its ceiling stays where the block set it. A block that is not in force is left as it is.
     *
     * @param now the time
     * @return the decision from now on, and whether a block in force was ended
     */
    public Cleared onClear(long now) {
        boolean cleared = block != null && block.inForce(now);
        if (cleared) {
            block = null;
        }
        return new Cleared(decide(now), cleared);
    }

    /**
     * Takes in a block of the host that another instance of dc met (the budget the instances share holds it): no
     * start until it ends, then L = 1 in slow start up to half the L now. It counts as a block of the host, and an
     * answer to an attempt sent before it is not a block again; the ceiling is left as it is (the instances' shares
     * bound what this one sends). A block that is not in force, or one this controller holds already (of the same or
     * a later count), changes nothing.
     *
     * @param now   the time
     * @param other the block, on this controller's clock
     * @return the decision from now on, and whether the block was taken in
     */
    Adopted onBlockedElsewhere(long now, Block other) {
        advance(now);
        boolean known = block != null && block.count() >= other.count();
        if (!other.inForce(now) || known) {
            return new Adopted(decide(now), false);
        }
        blocks = Math.max(blocks, other.count());
        cutFrom = limit;
        cutFactor = BLOCK;
        cutGeneration = generation;
        ssthresh = Math.max(1, limit / 2);
        limit = 1;
        phase = Phase.SLOW_START;
        generation++;
        blockGeneration = generation;
        block = new Block(blocks, other.untilNanos(), other.why());
        lastBlockNanos = now;
        blockedOnce = true;
        window = newWindow(now);
        return new Adopted(decide(now), true);
    }

    /**
     * The decision after a block of another instance was offered, and whether it was taken in.
     *
     * @param decision the decision from now on
     * @param adopted  whether the block was taken in
     */
    record Adopted(Decision decision, boolean adopted) {
    }

    /**
     * Whether a block is in force.
     *
     * @param now the time
     * @return {@code true} when it is
     */
    boolean blocked(long now) {
        return block != null && block.inForce(now);
    }

    /**
     * The decision after a block was cleared, and whether one was in force.
     *
     * @param decision the decision from now on
     * @param cleared  whether a block in force was ended
     */
    public record Cleared(Decision decision, boolean cleared) {
    }

    /**
     * Counts a retry against the budget.
     *
     * @param now the time
     */
    public void onRetry(long now) {
        retries.add(now);
    }

    private void ok(long now, Sample sample, boolean fresh) {
        answered = true;
        if (!sample.timed()) {
            // a request under another attempt's place (a page's script): its latency is the page's small resources,
            // not the host's answer to an attempt, so it would pull the median and the baseline down and make the
            // attempts that hold places look slow; it is no answer of a window either
            return;
        }
        if (fresh) {
            window.ok(sample.latencyNanos(), sample.inFlightWhenSent());
        }
        // an answer sent with few in flight measures the host, whatever its generation
        if (remeasuring && sample.inFlightWhenSent() <= defaults.baselines().remeasureAt()) {
            measure[measured++] = sample.latencyNanos();
            if (measured == measure.length) {
                baseline.clear();
                baseline.add(now, Window.percentile(measure, measured, MEDIAN));
                refreshed(now);
                settling = true;
                // the climb back starts a window of its own, which keeps what the window so far saw against the host
                Window climb = newWindow(now);
                climb.carry(window);
                window = climb;
            }
        }
    }

    private void refreshed(long now) {
        refreshedNanos = now;
        remeasuring = false;
    }

    private void busy(long now, Sample sample, boolean fresh, double factor) {
        if (fresh) {
            cut(now, factor);
        } else if (sample.generationWhenSent() == cutGeneration && factor < cutFactor) {
            // the window that cut cuts once, by the strongest of its answers
            limit = Math.min(limit, cutOf(cutFrom, factor));
            ssthresh = limit;
            cutFactor = factor;
        }
    }

    private void refused(long now, Sample sample, boolean fresh, boolean mayBlock) {
        if (!answered) {
            // a host that never answered dc refuses the request (its credentials), not dc
            return;
        }
        if (fresh) {
            window.bad(sample.inFlightWhenSent());
        }
        if (mayBlock && window.refusal() >= defaults.blocks().refusals()) {
            block(now, Outcome.REFUSED);
        }
    }

    // a BUSY_TOLD without a Retry-After pauses nothing
    private void pause(long now, Duration told) {
        Duration most = defaults.cuts().retryAfterMax();
        long until = now + (told.compareTo(most) > 0 ? most : told).toNanos();
        if (until - pauseUntilNanos > 0) {
            pauseUntilNanos = until;
        }
    }

    private void cut(long now, double factor) {
        cutFrom = limit;
        cutFactor = factor;
        cutGeneration = generation;
        limit = clamp(cutOf(limit, factor));
        ssthresh = limit;
        phase = Phase.AVOIDANCE;
        generation++;
        window = newWindow(now);
    }

    private void block(long now, Outcome why) {
        blocks++;
        ceiling = Math.max(1, limit / 2);
        cutFrom = limit;
        cutFactor = BLOCK;
        cutGeneration = generation;
        limit = 1;
        ssthresh = ceiling;
        phase = Phase.SLOW_START;
        generation++;
        blockGeneration = generation;
        Defaults.Blocks rules = defaults.blocks();
        block = new Block(blocks, now + rules.coolDown().toNanos(), why);
        lastBlockNanos = now;
        blockedOnce = true;
        window = newWindow(now);
    }

    // what time passing does: a block or a pause ends, a ceiling rises again, the baseline is measured again, a
    // window ends by its time
    private void advance(long now) {
        if (block != null && !block.inForce(now)) {
            block = null;
        }
        if (ceiling != NONE && block == null
                && (!blockedOnce || now - lastBlockNanos >= defaults.blocks().forget().toNanos())) {
            // a host that was busy once is not slow for ever
            ceiling = NONE;
        }
        if (!remeasuring && now - refreshedNanos >= defaults.baselines().remeasureAfter().toNanos()) {
            remeasuring = true;
            measured = 0;
        }
        if (now - window.startNanos() >= defaults.windows().longest().toNanos()) {
            endWindow(now);
        }
    }

    private void endWindow(long now) {
        Window over = window;
        int was = limit;
        boolean quiet = remeasuring || settling;
        settling = false;
        Latency latency = Latency.NORMAL;
        long median = -1;
        long p90 = -1;
        long base = -1;
        if (over.hasLatencies()) {
            median = over.percentile(MEDIAN);
            p90 = over.percentile(P90);
            base = baseline.at(now);
            if (base >= 0) {
                latency = Latency.of(p90, base, defaults.cuts());
            }
            if (base < 0 || median <= base) {
                refreshed(now);
            }
            baseline.add(now, median);
            medianNanos = median;
        }
        if (latency == Latency.CUT) {
            cut(now, defaults.cuts().slow());
        } else {
            if (over.bad() || latency == Latency.HOLD) {
                // the first signal that is not clean ends slow start
                phase = Phase.AVOIDANCE;
                ssthresh = limit;
            } else if (!quiet && 2L * over.inUse() >= limit) {
                grow();
            }
            // the next window is as long as the limit it starts with
            window = newWindow(now);
        }
        // its spacing is that of the decision this call ends with
        unspaced.add(new WindowEnded(was, limit, over.answers(), over.inUse(), median, p90, base, latency, quiet,
                now - over.startNanos(), -1));
    }

    private void grow() {
        if (phase == Phase.SLOW_START) {
            int top = Math.min(ssthresh, bound());
            limit = (int) Math.min(2L * limit, top);
            if (limit >= top) {
                phase = Phase.AVOIDANCE;
                ssthresh = limit;
            }
        } else {
            limit = (int) Math.min(limit + 1L, bound());
        }
    }

    /**
     * Takes the windows that ended since they were last taken, oldest first: what the window saw and what it decided,
     * with the spacing of the decision made when it ended, for the events. Taking them changes no decision; when they
     * are not taken, only the last few are kept.
     *
     * @return the windows, possibly none
     */
    List<WindowEnded> windowsEnded() {
        if (ended.isEmpty()) {
            return List.of();
        }
        List<WindowEnded> taken = new ArrayList<>(ended);
        ended.clear();
        return taken;
    }

    /**
     * A window that ended by its answers or its time (one a cut or a block ends early is not one): what it saw and
     * what it decided.
     *
     * @param limit         L in the window
     * @param next          L from its end
     * @param answers       the answers it counted
     * @param inUse         the most attempts in flight at once in it
     * @param p50Nanos      the median latency of its OK answers, or -1 when it had none
     * @param p90Nanos      their 90th percentile, or -1 when it had none
     * @param baselineNanos the baseline it was judged against, or -1 when there was none
     * @param latency       the class of its p90 against the baseline
     * @param measuring     whether the baseline was measured again in it, or it was the climb back after
     * @param lastedNanos   how long it lasted
     * @param spacingNanos  the spacing between two starts of the decision made when it ended
     */
    record WindowEnded(int limit, int next, int answers, int inUse, long p50Nanos, long p90Nanos, long baselineNanos,
                       Latency latency, boolean measuring, long lastedNanos, long spacingNanos) {

        WindowEnded spaced(long spacing) {
            return new WindowEnded(limit, next, answers, inUse, p50Nanos, p90Nanos, baselineNanos, latency, measuring,
                    lastedNanos, spacing);
        }
    }

    private Decision decide(long now) {
        int most = remeasuring ? Math.min(limit, defaults.baselines().remeasureAt()) : limit;
        long least = caps.leastSpacingNanos();
        long drip = Math.max(least, medianNanos / limit);
        double spread = 1 + defaults.jitter() * (2 * random.nextDouble() - 1);
        long spacing = Math.max(least, Math.round(drip * spread));
        long pause = pauseUntilNanos - now > 0 ? pauseUntilNanos : now;
        for (WindowEnded over : unspaced) {
            if (ended.size() == ENDED_KEPT) {
                ended.pollFirst();
            }
            ended.addLast(over.spaced(spacing));
        }
        unspaced.clear();
        return new Decision(most, Duration.ofNanos(spacing), pause, block, generation);
    }

    private Window newWindow(long now) {
        Defaults.Windows rules = defaults.windows();
        return new Window(now, Math.clamp(limit, rules.least(), rules.most()));
    }

    private int bound() {
        return Math.min(ceiling, caps.mostAtOnce());
    }

    private int clamp(int value) {
        return Math.max(1, Math.min(value, bound()));
    }

    private static int cutOf(int from, double factor) {
        return (int) Math.max(1, Math.floor(from * factor));
    }

    int limit() {
        return limit;
    }

    int ssthresh() {
        return ssthresh;
    }

    Phase phase() {
        return phase;
    }

    int ceiling() {
        return ceiling;
    }

    long generation() {
        return generation;
    }

    int blocks() {
        return blocks;
    }

    /**
     * The baseline as last measured.
     *
     * @return in nanoseconds, or -1 when there is none
     */
    long baselineNanos() {
        return baseline.last();
    }

    boolean remeasuring() {
        return remeasuring;
    }

    /**
     * The state as plain text: numbers, the phase and the block, never a URL.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "limit " + limit
                + ", ssthresh " + orNone(ssthresh)
                + ", " + phase
                + ", ceiling " + orNone(ceiling)
                + ", generation " + generation
                + ", window " + window.answers() + " of " + window.size()
                + ", baseline " + baseline.last() + " ns"
                + ", median " + medianNanos + " ns"
                + (remeasuring ? ", measuring the baseline again" : "")
                + ", pause until " + pauseUntilNanos
                + ", blocks " + blocks
                + ", block " + (block == null ? "none" : block.toString());
    }

    private static String orNone(int value) {
        return value == NONE ? "none" : Integer.toString(value);
    }
}
