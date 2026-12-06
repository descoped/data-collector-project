package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * The limiters of the hosts dc reaches, by host name in lower case (the budget key; scheme and port do not make
 * another host): one {@link Gate} per host, shared by every run that uses this registry. The server's tasks share one
 * registry for the JVM ({@link #shared()}), so a host is pressed by all of them together as by one; a worker built
 * alone has a registry of its own, unless it is told to share the JVM's.
 * <p>
 * Memory is bounded: a host that no run uses and no attempt is at is dropped once it has been idle for the
 * {@code idle} of the settings ({@code data.collector.limits.idle}, 10 minutes). A gate is made with the settings of
 * the run that reaches its host first; the server's tasks all have the server's configuration.
 * <p>
 * <b>What it keeps.</b> What the limiter learned of a host outlives its gate in a {@link HostStateStore}: a store in
 * memory by default, the server's own once it gives one ({@link #useStore}). The registry reads a host's state when it
 * makes its gate, and the gate starts where that left off; it writes it at once on a block (before the request that
 * met it fails) and on its clear, at most once a {@link #WRITE_EVERY} otherwise when it changed, and when it drops the
 * gate. A write is outside the gate's lock and never on the way of an attempt's start. What is read is fresh: a block
 * past its time is dropped, a ceiling rises again after {@code data.collector.limits.forget} without a block, and a
 * host not written for twice that long, with no block in force, is forgotten (when read, and by a sweep of the store
 * at most once an hour). A store that fails is logged at WARN by the host's name and counted; the limiter goes on in
 * memory, and no run fails for it.
 */
public final class HostLimiters {

    /**
     * The least time between two writes of a host that are not at once (a block, its clear and a gate dropped are).
     */
    static final Duration WRITE_EVERY = Duration.ofMinutes(1);

    private static final HostLimiters SHARED = new HostLimiters();
    private static final Logger LOG = LoggerFactory.getLogger(HostLimiters.class);
    // how often the registry looks for idle hosts, at most
    private static final long SWEEP_NANOS = Duration.ofSeconds(1).toNanos();
    // how often the store is swept of the hosts not written for twice the forget time, at most
    private static final long STORE_SWEEP_NANOS = Duration.ofHours(1).toNanos();
    private static final int NONE = Integer.MAX_VALUE;

    private final Clocks clocks;
    private final Map<String, Gate> gates = new LinkedHashMap<>();
    private final SplittableRandom seeds = new SplittableRandom();
    // the store in memory, and the stores given since, the last of which is in use
    private final HostStateStore memory;
    private final Deque<HostStateStore> given = new ArrayDeque<>();
    private volatile HostStateStore store;
    private volatile Duration forget = LimitSettings.STANDARD.forget();
    private final AtomicLong failures = new AtomicLong();
    private long sweptNanos;
    private long storeSweptNanos;

    /**
     * A registry of its own, on {@code System.nanoTime()}, with a store in memory.
     */
    public HostLimiters() {
        this(Clocks.SYSTEM, new MemoryHostStateStore());
    }

    HostLimiters(LongSupplier clock) {
        this(new Clocks(clock, InstantSource.system()), new MemoryHostStateStore());
    }

    /**
     * A registry on given clocks and store.
     *
     * @param clocks the clocks
     * @param store  the store it keeps what it learned in until it is given another
     */
    HostLimiters(Clocks clocks, HostStateStore store) {
        this.clocks = clocks;
        this.memory = store;
        this.store = store;
        this.sweptNanos = clocks.now();
        this.storeSweptNanos = sweptNanos;
    }

    /**
     * The registry of the JVM, which the server's tasks share.
     *
     * @return the registry
     */
    public static HostLimiters shared() {
        return SHARED;
    }

    /**
     * Joins a run to the gate of a host, made when no gate holds it, from what the store keeps of the host; idle
     * gates are dropped first, their state written.
     *
     * @param host     the host, in lower case
     * @param run      the run
     * @param rules    what the run's text says of the host: its caps, and the start of a gate made for it when the
     *                 store keeps nothing of it
     * @param places   the run's places
     * @param settings the run's settings
     * @param tell     what the gate decided
     * @return the gate
     */
    synchronized Gate join(String host, Object run, HostRules rules, int places, LimitSettings settings,
                           List<Gate.Change> tell) {
        long now = clocks.now();
        forget = settings.forget();
        if (now - sweptNanos >= SWEEP_NANOS) {
            sweptNanos = now;
            dropIdle(settings.idle());
        }
        if (now - storeSweptNanos >= STORE_SWEEP_NANOS) {
            storeSweptNanos = now;
            sweepStore();
        }
        Gate gate = gates.get(host);
        if (gate == null) {
            gate = made(host, rules, places, settings);
            gates.put(host, gate);
        }
        gate.register(run, rules.caps(), places, settings, tell);
        return gate;
    }

    // the gate of a host, from what the store keeps of it, or as the run starts it
    private Gate made(String host, HostRules rules, int places, LimitSettings settings) {
        Optional<StoredHost> kept = read(host, true);
        if (kept.isEmpty()) {
            return new Gate(host, rules, places, settings, seeds.split(), clocks);
        }
        StoredHost state = kept.get();
        return new Gate(host, rules, places, settings, seeds.split(), clocks, learned(state),
                state.block() == null ? "" : state.block().reason());
    }

    // drops the gates idle for the time, each written first if it learned something since it was last written
    private void dropIdle(Duration idle) {
        Iterator<Gate> each = gates.values().iterator();
        while (each.hasNext()) {
            Gate gate = each.next();
            if (gate.idle(idle)) {
                write(gate, false, 0);
                each.remove();
            }
        }
    }

    /**
     * What the registry holds for one host now: its gate, or else what the store keeps of it.
     *
     * @param host the host, in any case
     * @return its state, or empty when the registry has no gate for it and the store keeps nothing of it
     */
    public Optional<HostState> host(String host) {
        Optional<Gate> gate = gate(host);
        if (gate.isPresent()) {
            return gate.map(Gate::state);
        }
        return read(lower(host), false).map(state -> view(lower(host), state));
    }

    /**
     * Ends the block in force of a host now, as its cool-down would: the next attempt probes it at 1 at once. A block
     * the store keeps of a host the registry has no gate for is ended in the store. Logged at INFO, by the host's name
     * alone.
     *
     * @param host the host, in any case
     * @return whether a block was in force and is ended; {@code false} also when the registry holds nothing for the
     * host
     * @throws IllegalStateException when the block kept of a host without a gate cannot be ended in the store
     */
    public boolean clearBlock(String host) {
        String key = lower(host);
        boolean cleared;
        synchronized (this) {
            Gate gate = gates.get(key);
            if (gate != null) {
                cleared = gate.clearBlock();
                if (cleared) {
                    write(gate, true, 0);
                }
            } else {
                cleared = clearKept(key);
            }
        }
        if (cleared) {
            LOG.info("The block of the host {} is cleared: its next attempt probes it", key);
        }
        return cleared;
    }

    // ends the block the store keeps of a host; holds the registry's lock, so no gate is made from it meanwhile
    private boolean clearKept(String host) {
        Instant now = clocks.wall().instant();
        Optional<StoredHost> kept = read(host, false);
        if (kept.isEmpty() || !kept.get().blockedAt(now)) {
            return false;
        }
        try {
            store.save(host, kept.get().withoutBlock().writtenAt(now));
            return true;
        } catch (RuntimeException e) {
            failures.incrementAndGet();
            throw new IllegalStateException("The block of the host " + host + " cannot be ended in the store "
                    + store.name(), e);
        }
    }

    /**
     * The limits that would hold for a host if a run that says these rules of it joined it now: the caps combined
     * with those of the runs on it, where a gate made for it would start when the registry has none and the store
     * keeps nothing of it, how the run would read its answers, and what the registry holds for it.
     *
     * @param host   the host, in lower case
     * @param rules  what the run's text says of it
     * @param places the run's places
     * @return the limits
     */
    public HostPreview preview(String host, HostRules rules, int places) {
        Optional<Gate> gate = gate(host);
        if (gate.isPresent()) {
            return new HostPreview(host, gate.get().combinedWith(rules.caps(), places), null, rules.signals(),
                    gate.get().state());
        }
        Caps caps = Gate.combined(List.of(rules.caps()), List.of(Math.max(1, places)));
        Optional<HostState> kept = read(host, false).map(state -> view(host, state));
        return kept.map(state -> new HostPreview(host, caps, null, rules.signals(), state))
                .orElseGet(() -> new HostPreview(host, caps, rules.start(places), rules.signals(), null));
    }

    private synchronized Optional<Gate> gate(String host) {
        return Optional.ofNullable(gates.get(lower(host)));
    }

    /**
     * Removes a run from the gate of a host.
     *
     * @param gate the gate
     * @param run  the run
     * @param tell what the gate decided
     */
    synchronized void leave(Gate gate, Object run, List<Gate.Change> tell) {
        gate.unregister(run, tell);
    }

    /**
     * What the registry holds for each host it has a gate for now, by host name.
     *
     * @return the states
     */
    public List<HostState> hosts() {
        List<Gate> all;
        synchronized (this) {
            all = new ArrayList<>(gates.values());
        }
        return all.stream().map(Gate::state).sorted(Comparator.comparing(HostState::host)).toList();
    }

    /**
     * What the store keeps of each host the registry has no gate for now, by host name: each marked as kept.
     *
     * @return the states
     */
    public List<HostState> kept() {
        Set<String> inMemory;
        synchronized (this) {
            inMemory = new HashSet<>(gates.keySet());
        }
        HostStateStore from = store;
        List<String> names;
        try {
            names = from.hosts();
        } catch (RuntimeException e) {
            failed("The hosts of the store {} cannot be listed: {}", from.name(), e);
            return List.of();
        }
        List<HostState> kept = new ArrayList<>();
        for (String host : names) {
            if (!inMemory.contains(host)) {
                read(host, false).ifPresent(state -> kept.add(view(host, state)));
            }
        }
        return kept;
    }

    /**
     * The store in use, as the health shows it: its name, the hosts it keeps, and the reads and writes of it that
     * failed since the registry was made.
     *
     * @return the store's state
     */
    public StoreState store() {
        HostStateStore from = store;
        int count;
        try {
            count = from.hosts().size();
        } catch (RuntimeException e) {
            failed("The hosts of the store {} cannot be counted: {}", from.name(), e);
            count = -1;
        }
        return new StoreState(from.name(), count, failures.get());
    }

    /**
     * The store of host state as the health shows it.
     *
     * @param name     the store's name, such as {@code local}
     * @param hosts    the hosts it keeps, or -1 when they cannot be counted
     * @param failures the reads and writes of it that failed
     */
    public record StoreState(String name, int hosts, long failures) {
    }

    /**
     * Gives the registry a store to keep what it learns in, in place of the one it has, until the store is released:
     * the hosts it has a gate for are written to it as they change, the hosts it makes a gate for are read from it.
     * The store is swept of the hosts not written for twice the forget time. A store given twice (two servers on one
     * store in one JVM) is in use until it is released twice.
     *
     * @param given  the store
     * @param forget how long after its last block a ceiling rises again ({@code data.collector.limits.forget})
     */
    public synchronized void useStore(HostStateStore given, Duration forget) {
        this.given.addLast(given);
        this.store = given;
        this.forget = forget;
        storeSweptNanos = clocks.now();
        sweepStore();
    }

    /**
     * Releases a store given: when it is no longer given, what every gate learned since it was written is written to
     * it, the gates no run uses are dropped (the next store keeps what it keeps of them), and the store given before,
     * or the one in memory, is in use. The store itself is not closed.
     *
     * @param released the store
     */
    public synchronized void releaseStore(HostStateStore released) {
        if (!given.removeLastOccurrence(released) || given.contains(released)) {
            return;
        }
        if (store == released) {
            gates.values().forEach(gate -> write(gate, false, 0));
            gates.values().removeIf(gate -> gate.idle(Duration.ZERO));
            store = given.isEmpty() ? memory : given.peekLast();
        }
    }

    /**
     * Writes what a gate learned, after an answer: at once on a block, else when it changed and was last written at
     * least {@link #WRITE_EVERY} ago. Outside the gate's lock; never throws.
     *
     * @param gate    the gate
     * @param blocked whether the answer made a block
     */
    void answered(Gate gate, boolean blocked) {
        write(gate, blocked, WRITE_EVERY.toNanos());
    }

    // writes what a gate learned into the store in use, one write of the gate at a time, in the order they are taken;
    // a write that is not at once is left to a later answer while another write of the gate is on its way, so no
    // answer waits for the store but one that made a block
    private void write(Gate gate, boolean atOnce, long every) {
        ReentrantLock writing = gate.writing();
        if (atOnce || every == 0) {
            writing.lock();
        } else if (!writing.tryLock()) {
            return;
        }
        try {
            Gate.Keep keep = gate.toKeep(atOnce, every);
            if (keep == null) {
                return;
            }
            HostStateStore into = store;
            try {
                into.save(gate.host(), stored(keep));
            } catch (RuntimeException e) {
                failed("The state of the host {} is not written to the store: the limiter goes on in memory ({})",
                        gate.host(), e);
            }
        } finally {
            writing.unlock();
        }
    }

    // what the store keeps of a host, fresh: a block past its time dropped, a ceiling past the forget time dropped;
    // a host not written for twice the forget time, with no block in force, is nothing (and forgotten when asked)
    private Optional<StoredHost> read(String host, boolean forgetStale) {
        HostStateStore from = store;
        Optional<StoredHost> loaded;
        try {
            loaded = from.load(host);
        } catch (RuntimeException e) {
            failed("The kept state of the host {} cannot be read: the limiter starts it from nothing ({})", host, e);
            return Optional.empty();
        }
        if (loaded.isEmpty()) {
            return loaded;
        }
        Instant now = clocks.wall().instant();
        StoredHost state = loaded.get();
        boolean blocked = state.blockedAt(now);
        if (!blocked && state.written().isBefore(before(now, forget.multipliedBy(2)))) {
            if (forgetStale) {
                try {
                    from.delete(host);
                } catch (RuntimeException e) {
                    failed("The stale state of the host {} cannot be forgotten: {}", host, e);
                }
            }
            return Optional.empty();
        }
        StoredHost fresh = blocked ? state : state.withoutBlock();
        if (fresh.ceiling() != null && !blocked
                && (fresh.lastBlock() == null || !fresh.lastBlock().isAfter(before(now, forget)))) {
            fresh = fresh.withoutCeiling();
        }
        return Optional.of(fresh);
    }

    private void sweepStore() {
        Instant now = clocks.wall().instant();
        HostStateStore from = store;
        try {
            int forgotten = from.deleteStale(before(now, forget.multipliedBy(2)), now);
            if (forgotten > 0) {
                LOG.info("The store of host state forgot {} hosts not written for twice the forget time", forgotten);
            }
        } catch (RuntimeException e) {
            failed("The store {} cannot be swept: {}", from.name(), e);
        }
    }

    // a time so long before another, or the least time there is
    private static Instant before(Instant now, Duration distance) {
        try {
            return now.minus(distance);
        } catch (DateTimeException | ArithmeticException _) {
            return Instant.MIN;
        }
    }

    // a failure of the store, logged at WARN by the host's name or the store's, and the kind of the failure alone:
    // its message may say more than a log may
    private void failed(String message, String name, RuntimeException e) {
        failures.incrementAndGet();
        LOG.warn(message, name, e.getClass().getSimpleName());
    }

    // what the store keeps, on the gate's clock
    private Learned learned(StoredHost state) {
        StoredHost.Block kept = state.block();
        Block block = kept == null ? null
                : new Block(kept.count(), clocks.nanosOf(kept.until()), outcome(kept.why()));
        return new Learned(state.limit(), state.ssthresh() == null ? NONE : state.ssthresh(),
                state.ceiling() == null ? NONE : state.ceiling(),
                state.baseline() == null ? -1 : state.baseline().toNanos(), block, kept == null ? 0 : kept.count(),
                state.lastBlock() == null ? 0 : clocks.nanosOf(state.lastBlock()), state.lastBlock() != null);
    }

    private static Outcome outcome(String why) {
        return Outcome.REFUSED.name().equals(why) ? Outcome.REFUSED : Outcome.BLOCKED;
    }

    // what a gate learned, as the store keeps it, on the wall clock
    private StoredHost stored(Gate.Keep keep) {
        Learned learned = keep.learned();
        long now = clocks.now();
        Block block = learned.block();
        StoredHost.Block kept = block == null || !block.inForce(now) ? null
                : new StoredHost.Block(clocks.wallOf(block.untilNanos()), block.why().name(), keep.why(),
                block.count());
        return new StoredHost(Math.max(1, learned.limit()), learned.ssthresh() == NONE ? null : learned.ssthresh(),
                learned.ceiling() == NONE ? null : Math.max(1, learned.ceiling()),
                learned.baselineNanos() < 0 ? null : Duration.ofNanos(learned.baselineNanos()), kept,
                learned.blocked() ? clocks.wallOf(learned.lastBlockNanos()) : null, clocks.wall().instant());
    }

    // what the store keeps of a host, as the health shows it: nothing in flight, no run
    private HostState view(String host, StoredHost state) {
        Instant now = clocks.wall().instant();
        StoredHost.Block block = state.block();
        HostState.BlockState blocked = block == null || !block.until().isAfter(now) ? null
                : new HostState.BlockState(block.why(), Duration.between(now, block.until()), block.count());
        return new HostState(host, state.limit(), 0, 0, Duration.ZERO, Duration.ZERO, blocked, 0, 0,
                state.ceiling(), true);
    }

    private static String lower(String host) {
        return host.toLowerCase(Locale.ROOT);
    }

    /**
     * The places held now, on every host: 0 when no attempt is in flight. A run gives back every place it took
     * before it ends.
     *
     * @return the count
     */
    public int openPasses() {
        List<Gate> all;
        synchronized (this) {
            all = new ArrayList<>(gates.values());
        }
        return all.stream().mapToInt(Gate::inFlight).sum();
    }

    /**
     * Forgets every host that no run uses and no attempt is at, whatever it learned, and every host the store keeps:
     * a test starts from nothing.
     */
    public synchronized void clear() {
        gates.values().removeIf(gate -> gate.idle(Duration.ZERO));
        HostStateStore from = store;
        from.hosts().forEach(from::delete);
    }
}
