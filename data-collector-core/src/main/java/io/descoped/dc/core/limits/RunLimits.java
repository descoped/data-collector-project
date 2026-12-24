package io.descoped.dc.core.limits;

import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.UnitBudget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * The limiter as one run sees it: every attempt of every request of the run, to any host, takes a place at the gate
 * of its host ({@link #enter}) and gives it back when its answer is in or it is given up ({@link Pass#close()}). The
 * run joins a host's gate the first time it reaches it, with the caps its text declares for that host, and leaves
 * every gate when it ends ({@link #close()}), so its caps go with it: a host the run never sends to is never limited
 * by what its text says of it. How the run reads the answers of a host ({@link #signals}) is its own.
 * <p>
 * A place is held for one attempt's send and answer only: never across a login, a back-off, a pause or a wait for
 * another place. The run counts its places: when it ends, every place it took has been given back, and one that has
 * not (a defect) is logged. A request a fetcher makes of its own ({@link #enterOwn}) may end after the run left: the
 * fetcher stops the waits still on their way when its fetch ends, but waits for them only a while. Its pass then gives
 * back to the gate it entered, which asks nothing of a run it no longer has and is not dropped while such a request is
 * out, and a run that left joins no host again: its caps never hold at a host for good.
 * <p>
 * What a gate decides is told through the run's {@link HostEvents} and logged: a block and a pause at INFO, a change
 * of the limit at DEBUG, by the host's name alone. A change of the limit is told only when an answer of the host made
 * it; one the caps of the runs made is only logged. Each window of the controller that ends is told once, not logged;
 * one that a renewal of a lease ended is told with the run's next attempt or answer.
 */
public final class RunLimits implements AutoCloseable {

    /**
     * No limits: a dry run, which sends nothing and waits for nothing.
     */
    public static final RunLimits NONE = new RunLimits(null, Map.of(), 1, LimitSettings.STANDARD, HostEvents.NONE);

    private static final Logger LOG = LoggerFactory.getLogger(RunLimits.class);

    // the pass of an attempt with no limits, or to a URL without a host
    private static final Pass FREE = new Pass() {
        @Override
        public void answered(Answer answer) {
            // nothing holds it
        }

        @Override
        public Cost cost() {
            return null;
        }

        @Override
        public List<UnitBudget> budgets() {
            return List.of();
        }

        @Override
        public void read(long added, List<BudgetWord> words) {
            // nothing counts it
        }

        @Override
        public void close() {
            // nothing to give back
        }
    };

    private final HostLimiters registry;
    private final Map<String, HostRules> rules;
    private final int places;
    private final LimitSettings settings;
    private final HostEvents events;
    private final Map<String, Gate> joined = new ConcurrentHashMap<>();
    // the passes of the run's attempts, and of the requests a fetcher makes of its own, not yet closed
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger own = new AtomicInteger();
    // a gate is joined under the read lock, and the run leaves under the write lock: after it left, it joins none
    private final ReentrantReadWriteLock leaving = new ReentrantReadWriteLock();
    private boolean closed;

    private RunLimits(HostLimiters registry, Map<String, HostRules> rules, int places, LimitSettings settings,
                      HostEvents events) {
        this.registry = registry;
        this.rules = new ConcurrentHashMap<>(rules);
        this.places = places;
        this.settings = settings;
        this.events = events;
    }

    /**
     * The limits of a run.
     *
     * @param registry the registry of the hosts
     * @param rules    what the run's text says of each host it names, by host in lower case; a host it does not name
     *                 has no caps, dc's start and no signals of the text
     * @param places   the run's places ({@code data.collector.worker.threads}): the most attempts of the run at once,
     *                 and where a new gate starts when the text says neither {@code start with} nor
     *                 {@code at most n at once} for its host
     * @param settings the operator's settings
     * @param events   what the run tells
     * @return the limits
     */
    public static RunLimits of(HostLimiters registry, Map<String, HostRules> rules, int places,
                               LimitSettings settings, HostEvents events) {
        return new RunLimits(registry, rules, places, settings, events);
    }

    /**
     * How the run's text says the host of a URL speaks: what decides the kind of its answers to the run.
     *
     * @param url the URL
     * @return the signals of its host, or {@link Signals#NONE}
     */
    public Signals signals(String url) {
        String host = host(url);
        HostRules said = host == null ? null : rules.get(host);
        return said == null ? Signals.NONE : said.signals();
    }

    /**
     * The host of a URL, the budget key of the limiter: its host name in lower case.
     *
     * @param url the URL
     * @return the host, or {@code null} when the URL has none
     */
    public static String host(String url) {
        if (url == null) {
            return null;
        }
        try {
            String host = URI.create(url).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * Sets the {@code crawl-delay} of a host's {@code robots.txt} as a cap of the run on the host: its starts are at
     * least that far apart. The run's caps on the host change at once, when it has joined it, else when it does.
     *
     * @param host  the host, in lower case
     * @param delay the delay
     */
    public void crawlDelay(String host, Duration delay) {
        HostRules said = rules.getOrDefault(host, HostRules.NONE);
        Caps caps = said.caps();
        HostRules delayed = said.withCaps(new Caps(caps.atOnce(), caps.minSpacing(), delay, caps.ceiling()));
        rules.put(host, delayed);
        Gate gate = registry == null ? null : joined.get(host);
        if (gate != null) {
            List<Gate.Change> tell = new ArrayList<>(1);
            gate.recap(this, delayed.caps(), tell);
            tell(host, tell);
        }
    }

    /**
     * Waits until an attempt to a URL may be sent, and holds its place until the pass is closed.
     *
     * @param url the URL of the attempt
     * @return the pass
     * @throws InterruptedException when the thread is interrupted while it waits; the attempt holds no place then
     * @throws HostBlockedException when the host has blocked dc
     */
    public Pass enter(String url) throws InterruptedException {
        return enter(url, "GET");
    }

    /**
     * Waits until an attempt of a method to a URL may be sent, and holds its place until the pass is closed. It costs
     * the units of the host's budgets the first cost line that holds for it says, else 1.
     *
     * @param url    the URL of the attempt
     * @param method its method
     * @return the pass
     * @throws InterruptedException     when the thread is interrupted while it waits; the attempt holds no place then
     * @throws HostBlockedException     when the host has blocked dc
     * @throws HostBudgetSpentException when the units of a budget of the host would not come free in time
     */
    public Pass enter(String url, String method) throws InterruptedException {
        String host = registry == null ? null : host(url);
        if (host == null) {
            return FREE;
        }
        Gate gate = gate(host);
        HostRules said = rules.getOrDefault(host, HostRules.NONE);
        Cost line = said.cost(method, url);
        Spending.Charge charge = line == null ? Spending.Charge.ONE
                : new Spending.Charge(line.units(), line, line.reading() != null);
        List<Gate.Change> tell = new ArrayList<>(1);
        Gate.Admission admission;
        try {
            admission = gate.enter(this, charge, tell);
        } finally {
            tell(host, tell);
        }
        open.incrementAndGet();
        return new GatePass(gate, admission, line, said.budgets(), open);
    }

    /**
     * Registers the run on the host of a URL without a request, as its first request does: its caps and its budgets are
     * in force there until the run is closed, whether it sends anything or not.
     *
     * @param url the URL
     * @throws IllegalStateException when the run has left its hosts ({@link #close()}): it joins none again
     */
    public void join(String url) {
        String host = registry == null ? null : host(url);
        if (host != null) {
            gate(host);
        }
    }

    /**
     * Waits, within a time, until a request a fetcher makes of its own may start (a script or an image of a page a
     * browser renders), while it fetches an attempt of the run, and holds what it takes until the pass is closed. It
     * costs and counts as an attempt of the run does: the spacing, the units of the host's budgets by the cost line
     * that holds for it, a pause and a block. A request to the host of the attempt runs under the place that attempt
     * holds there, and takes none, so it never waits for that place; one to another host takes a place there. It
     * never waits past the time: a request whose start would come later is not let start.
     *
     * @param url    the URL of the request
     * @param method its method
     * @param page   the URL of the attempt it is made for, which holds its place at its host
     * @param within the longest it waits
     * @return the pass, or {@code null} when it would not start within the time
     * @throws InterruptedException     when the thread is interrupted while it waits; it holds nothing then
     * @throws HostBlockedException     when the host has blocked dc
     * @throws HostBudgetSpentException when the units of a budget of the host would not come free in time
     * @throws IllegalStateException    when the run has left its hosts ({@link #close()}): it joins none again
     */
    public Pass enterOwn(String url, String method, String page, Duration within) throws InterruptedException {
        String host = registry == null ? null : host(url);
        if (host == null) {
            return FREE;
        }
        Gate gate = gate(host);
        HostRules said = rules.getOrDefault(host, HostRules.NONE);
        Cost line = said.cost(method, url);
        Spending.Charge charge = line == null ? Spending.Charge.ONE
                : new Spending.Charge(line.units(), line, line.reading() != null);
        List<Gate.Change> tell = new ArrayList<>(1);
        Gate.Admission admission;
        try {
            admission = gate.enter(this, charge, !host.equals(host(page)), within, tell);
        } finally {
            tell(host, tell);
        }
        if (admission == null) {
            return null;
        }
        own.incrementAndGet();
        return new GatePass(gate, admission, line, said.budgets(), own);
    }

    /**
     * Whether a budget of the host of a URL is in force: a run on the host declares one. A {@code Retry-After} longer
     * than the longest pause from such a host holds its budget, and does not fail the request.
     *
     * @param url the URL
     * @return {@code true} when one is
     */
    public boolean budgeted(String url) {
        String host = registry == null ? null : host(url);
        Gate gate = host == null ? null : joined.get(host);
        return gate != null && gate.budgeted();
    }

    /**
     * Whether a failed attempt may be tried again: its host has not blocked dc, and the host's retry budget is not
     * spent; a retry that may is counted against it. A refused retry is told and logged.
     *
     * @param failed the pass of the attempt that failed, closed
     * @return {@code true} when it may
     */
    public boolean retry(Pass failed) {
        if (!(failed instanceof GatePass pass) || pass.gate.retry(this)) {
            return true;
        }
        String host = pass.gate.host();
        LOG.info("A failed attempt to {} is not retried: the host's retry budget is spent, or it blocked dc",
                host);
        events.retryRefused(host);
        return false;
    }

    /**
     * The places of the run held now.
     *
     * @return the count
     */
    public int openPasses() {
        return open.get() + own.get();
    }

    /**
     * Leaves every gate the run joined. A place still held is a defect: it is logged.
     */
    @Override
    public void close() {
        if (registry == null) {
            return;
        }
        leaving.writeLock().lock();
        try {
            closed = true;
        } finally {
            leaving.writeLock().unlock();
        }
        int left = open.get();
        if (left != 0) {
            LOG.error("A run ended with {} permits of the host limiter not released", left);
        }
        int out = own.get();
        if (out != 0) {
            // a wait the fetcher stopped that ended after its fetch: its pass gives back what it took when it closes
            LOG.debug("A run ended with {} of a fetcher's own requests still in flight; each releases what it"
                    + " acquired when it ends", out);
        }
        joined.forEach((host, gate) -> {
            List<Gate.Change> tell = new ArrayList<>(1);
            registry.leave(gate, this, tell);
            tell(host, tell);
        });
        joined.clear();
    }

    Gate gate(String host) {
        Gate gate = joined.get(host);
        if (gate != null) {
            return gate;
        }
        List<Gate.Change> tell = new ArrayList<>(1);
        leaving.readLock().lock();
        try {
            if (closed) {
                throw new IllegalStateException("The run has ended: it joins no host");
            }
            gate = joined.computeIfAbsent(host, _ -> registry.join(host, this, rules.getOrDefault(host,
                    HostRules.NONE), places, settings, tell));
        } finally {
            leaving.readLock().unlock();
        }
        tell(host, tell);
        return gate;
    }

    // tells what a gate decided, outside its lock, and logs it by the host's name alone
    private void tell(String host, List<Gate.Change> changes) {
        for (Gate.Change change : changes) {
            switch (change) {
                case Gate.Change.Limit(var from, var to, var why, var answer) -> {
                    LOG.debug("The concurrency limit of {} is {}, was {}: {}", host, to, from, why);
                    // only what an answer of the host made is told: the caps of the runs are no word of the host
                    if (answer) {
                        events.limitChanged(host, from, to, why);
                    }
                }
                case Gate.Change.Pause(var lasts, var why) -> {
                    LOG.info("The host {} is paused for {} ms: {}", host, lasts.toMillis(), why);
                    events.hostPaused(host, lasts, why);
                }
                case Gate.Change.Blocked(var why, var last) -> {
                    LOG.info("The host {} blocked dc: {}{}", host, why,
                            last ? "; it ends the run's work on the host" : "");
                    events.hostBlocked(host, why, last);
                }
                case Gate.Change.Window(var window) -> events.limitWindowEnded(host, window);
                case Gate.Change.Held(var lasts) -> LOG.info("The budgets of {} are held for {} s: its quota is"
                        + " spent", host, lasts.toSeconds());
                case Gate.Change.BudgetWait(var wait, var what) -> {
                    LOG.debug("An attempt to {} waits up to {} ms for {}", host, wait.toMillis(), what);
                    events.hostBudgetWaited(host, wait, what);
                }
                case Gate.Change.BudgetEnded(var what) -> {
                    LOG.info("The host {}: {} is spent; it ends the run's work on the host", host, what);
                    events.hostBudgetEnded(host, what);
                }
            }
        }
    }

    /**
     * The place of one attempt: given back when it is closed, with the attempt's answer, when it had one, told to
     * the host's limiter.
     */
    public interface Pass extends AutoCloseable {

        /**
         * Tells the attempt's answer; told once, before the pass is closed. A pass closed without one gives its place
         * back and tells nothing (the attempt was given up).
         *
         * @param answer the answer
         */
        void answered(Answer answer);

        /**
         * The cost line that holds for the attempt, whose reading of the answer the caller does.
         *
         * @return the line, or {@code null} when the attempt costs 1
         */
        Cost cost();

        /**
         * The budgets the run's text declares of the attempt's host, whose word in the answer the caller reads.
         *
         * @return the budgets
         */
        List<UnitBudget> budgets();

        /**
         * Tells what the attempt's answer says of the host's budgets; told at most once, before the pass is closed.
         *
         * @param added the units the answer adds to the attempt's cost, or below zero for units it gives back
         * @param words the source's word on the budgets
         */
        void read(long added, List<BudgetWord> words);

        /**
         * The time now on the limiter's wall clock, against which a source's word on when a budget renews (so many
         * seconds from now) is read.
         *
         * @return the time
         */
        default Instant now() {
            return Instant.now();
        }

        /**
         * Gives the place back.
         */
        @Override
        void close();
    }

    /**
     * The source's word on one budget, in an answer.
     *
     * @param budget the budget
     * @param left   what it says is left, or {@code null}
     * @param renews when it says the budget renews, or {@code null}
     */
    public record BudgetWord(UnitBudget budget, Long left, Instant renews) {

        /**
         * Checks the word.
         *
         * @throws NullPointerException when the budget is {@code null}
         */
        public BudgetWord {
            Objects.requireNonNull(budget, "budget");
        }
    }

    // a place at a gate
    private final class GatePass implements Pass {
        private final Gate gate;
        private final Gate.Admission admission;
        private final Cost line;
        private final List<UnitBudget> budgets;
        private Answer answer;
        private Gate.Reading reading;
        // the count of the run's passes it is one of
        private final AtomicInteger count;
        private boolean given;

        GatePass(Gate gate, Gate.Admission admission, Cost line, List<UnitBudget> budgets, AtomicInteger count) {
            this.gate = gate;
            this.admission = admission;
            this.line = line;
            this.budgets = budgets;
            this.count = count;
        }

        @Override
        public void answered(Answer answer) {
            this.answer = answer;
        }

        @Override
        public Cost cost() {
            return line;
        }

        @Override
        public List<UnitBudget> budgets() {
            return budgets;
        }

        @Override
        public Instant now() {
            return gate.wallNow();
        }

        @Override
        public void read(long added, List<BudgetWord> words) {
            reading = new Gate.Reading(added, words.stream().map(word -> new Gate.Word(new Spending.Key(
                    word.budget().window(), word.budget().fixed()), word.left(),
                    word.renews() == null ? null : Spending.millis(word.renews()))).toList());
        }

        @Override
        public void close() {
            if (given) {
                return;
            }
            given = true;
            count.decrementAndGet();
            List<Gate.Change> tell = new ArrayList<>(1);
            try {
                gate.release(RunLimits.this, admission, answer, reading, tell);
            } finally {
                // what the gate learned is written before anything is told, and a block before the request that met
                // it fails: the request fails after its pass is closed
                registry.answered(gate, tell.stream().anyMatch(change -> change instanceof Gate.Change.Blocked
                        || change instanceof Gate.Change.Held));
                tell(gate.host(), tell);
            }
        }
    }
}
