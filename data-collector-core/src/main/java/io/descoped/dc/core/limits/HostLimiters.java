package io.descoped.dc.core.limits;

import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.Spent;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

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
 * past its time is dropped (its count is kept), a ceiling rises again after {@code data.collector.limits.forget}
 * without a block, and a host not written for twice that long, with no block in force, is forgotten (when read, and by
 * a sweep of the store at most once an hour). The forget time is the server's, given with its store; a run's settings
 * set it for the run's controllers only. A store that fails is logged at WARN by the host's name and counted; the
 * limiter goes on in memory, and no run fails for it.
 * <p>
 * <b>Several instances.</b> When the store is {@linkplain HostStateStore#shared() shared} by instances of dc, the
 * registry is one instance (an id of its own, a UUIDv7) and shares the budget of each host and egress with the others
 * ({@link Leases}): it takes a lease on a host's budget when it makes its gate, renews each lease every lease period on
 * a thread of its own ({@code dc-host-leases}), writes a block at once by renewing then (before the request that met
 * it fails), gives a lease back when it drops the gate or the store, and applies each share at the gate. What it
 * learned is written with each renewal, not once a minute. A renewal that fails (the store cannot be reached) drops
 * the gate to the safe share ({@link Share#fallback}) until a renewal succeeds: an outage never makes dc press harder.
 * The first failure of an outage is logged at WARN, with the kind of failure alone, and its end at INFO; the health
 * shows whether the store is reached and how many hosts are in their safe share.
 * <p>
 * <b>Units.</b> On a shared store the units of a host's budgets are shared as well ({@link Allotments}): a lease on the
 * host's units key, without the egress, renewed with the lease on its budget and at once on a hold, taken when a run
 * that declares a budget joins the host, and given back with the other. A renewal that fails leaves the allotments as
 * they were: the instance spends what is left of them until its lease ends, then holds.
 * <p>
 * <b>Locks.</b> The registry's monitor guards the gates by host, the states handed to be written that are not written
 * yet (a dropped gate's, a cleared block's: a gate made meanwhile starts from them, not from the store), the hosts
 * whose lease is being given back, the count of those writes done, the stores given and how each shares, the renewer
 * and the times of the sweeps. It is never held across a call of the store: a host's state, or its first lease, is
 * read before it is taken (and dropped when another run made the gate meanwhile, or read again when a write of the
 * host was done meanwhile), and a dropped gate is written or its lease given back, and the store swept, after it is
 * released. A gate's lock guards its counts and its decision; the gate's {@code writing} lock orders its writes and
 * renewals. The order is the registry's monitor, then a gate's lock; a gate's {@code writing} lock, then its lock;
 * never the other way.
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
    private final SplittableRandom seeds = new SplittableRandom();
    // the store in memory
    private final HostStateStore memory;
    private final AtomicLong failures = new AtomicLong();
    private final AtomicReference<HostStateStore> store = new AtomicReference<>();
    private volatile Duration forget = LimitSettings.STANDARD.forget();
    // this registry as an instance of dc on a shared store; how it shares, null when its store is not shared; whether
    // the shared store could not be reached at the last try
    private final String instance = TimeOrderedIds.generate().toString();
    private final AtomicReference<Sharing> sharing = new AtomicReference<>();
    private final AtomicBoolean unreachable = new AtomicBoolean();
    // the refresh tokens the runs of this registry use, and the locks of their renewals in a shared store
    private final Renewals renewals = new Renewals(() -> sharing.get() == null ? null : store.get(), instance);

    // guarded by the registry's monitor
    private final Map<String, Gate> gates = new LinkedHashMap<>();
    private final Map<String, Pending> pending = new HashMap<>();
    private final Set<String> releasing = new HashSet<>();
    private final Deque<HostStateStore> given = new ArrayDeque<>();
    private final Map<HostStateStore, Sharing> sharings = new IdentityHashMap<>();
    private Thread renewer;
    private long written;
    private long sweptNanos;
    private long storeSweptNanos;

    /**
     * A state handed to be written to a store, and not written yet.
     *
     * @param state the state
     * @param into  the store
     */
    private record Pending(StoredHost state, HostStateStore into) {
    }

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
        this.store.set(store);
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
     * The refresh tokens the runs of this registry use, and the locks of their renewals across instances of dc on a
     * shared host state store.
     *
     * @return the renewals
     */
    public Renewals renewals() {
        return renewals;
    }

    /**
     * Joins a run to the gate of a host, made when no gate holds it, from what the store keeps of the host (read before
     * the registry's lock is taken; on a shared store, with the first lease on the host's budget); then the gates idle
     * for the run's idle time are dropped, and written or their leases given back after the lock is released.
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
    Gate join(String host, Object run, HostRules rules, int places, LimitSettings settings, List<Gate.Change> tell) {
        Sharing on = sharing.get();
        if (on != null) {
            return joinShared(on, host, run, rules, places, settings, tell);
        }
        while (true) {
            Gate existing;
            Pending handed;
            long seen;
            synchronized (this) {
                existing = gates.get(host);
                handed = pending.get(host);
                seen = written;
            }
            Optional<StoredHost> kept;
            if (existing != null) {
                kept = Optional.empty();
            } else {
                kept = handed != null ? fresh(handed.state()) : read(host, true);
            }
            Gate gate;
            List<Runnable> dropped;
            boolean sweep;
            synchronized (this) {
                gate = gates.get(host);
                if (gate == null) {
                    Pending now = pending.get(host);
                    if (now != null && now != handed) {
                        kept = fresh(now.state());
                    } else if (now == null && handed == null && (existing != null || written != seen)) {
                        // the gate was dropped, or a write of a host was done, since the store was looked at: read
                        // it again, outside the lock
                        continue;
                    }
                    gate = made(host, rules, places, settings, kept);
                    gates.put(host, gate);
                }
                gate.register(run, rules, places, settings, tell);
                dropped = dropIdleIfDue(settings.idle());
                sweep = sweepDue();
            }
            afterLock(dropped, sweep);
            return gate;
        }
    }

    // joins a run to a gate on a shared store: a gate made takes its first lease, outside the registry's lock, and
    // starts from the budget's state with its share; a lease of the host being given back is given back first
    private Gate joinShared(Sharing on, String host, Object run, HostRules rules, int places, LimitSettings settings,
                            List<Gate.Change> tell) {
        Gate existing;
        synchronized (this) {
            existing = gates.get(host);
            if (existing != null) {
                existing.register(run, rules, places, settings, tell);
            } else {
                awaitReleased(host);
            }
        }
        if (existing != null) {
            firstUnits(existing, on, rules);
            return existing;
        }
        HostStateStore into = store.get();
        Caps caps = rules.caps();
        Leases.Report report = new Leases.Report(instance, 0, 0, null, caps.atOnce(),
                caps.leastSpacingNanos() > 0 ? Duration.ofNanos(caps.leastSpacingNanos()) : null, null, false);
        Instant wall = clocks.wall().instant();
        Leases.Renewed first = lease(into, on, host, budget -> Leases.renew(budget, report, wall, on.lease(), forget));
        List<Gate.Change> told = new ArrayList<>();
        Gate gate;
        List<Runnable> dropped;
        boolean sweep;
        synchronized (this) {
            gate = gates.get(host);
            if (gate == null) {
                Optional<StoredHost> kept = first == null || first.budget().state() == null ? Optional.empty()
                        : fresh(first.budget().state());
                gate = made(host, rules, places, settings, kept);
                gate.shareUnits(true);
                gates.put(host, gate);
                if (first == null) {
                    gate.fallback(told);
                } else {
                    gate.renewed(first.share(), kept.orElse(null), 0, told);
                }
            }
            gate.register(run, rules, places, settings, tell);
            dropped = dropIdleIfDue(settings.idle());
            sweep = sweepDue();
        }
        logged(host, told);
        afterLock(dropped, sweep);
        firstUnits(gate, on, rules);
        return gate;
    }

    // a run that declares a budget of a host on a shared store: an allotment of its units before its first attempt
    private void firstUnits(Gate gate, Sharing on, HostRules rules) {
        if (rules.budgets().isEmpty()) {
            return;
        }
        ReentrantLock writing = gate.writing();
        writing.lock();
        try {
            gate.shareUnits(true);
            units(gate, on);
        } finally {
            writing.unlock();
        }
    }

    // waits, holding the registry's monitor, until no lease of the host is being given back: a lease taken meanwhile
    // would be given back with it. An interrupt is kept and set again once the wait ends: set at once, it would make
    // each wait() throw at once and the loop spin holding the monitor the release needs
    @SuppressWarnings("java:S2142")
    private synchronized void awaitReleased(String host) {
        boolean interrupted = false;
        while (releasing.contains(host)) {
            try {
                wait();
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // the idle gates dropped when a look is due, each with what to do after the registry's lock; holds it
    private List<Runnable> dropIdleIfDue(Duration idle) {
        long now = clocks.now();
        if (now - sweptNanos < SWEEP_NANOS) {
            return List.of();
        }
        sweptNanos = now;
        return dropIdle(idle);
    }

    // whether a sweep of the store is due, noted as done; holds the registry's lock
    private boolean sweepDue() {
        long now = clocks.now();
        if (now - storeSweptNanos < STORE_SWEEP_NANOS) {
            return false;
        }
        storeSweptNanos = now;
        return true;
    }

    // what is left to do after the registry's lock: the dropped gates written or their leases given back, the sweep
    private void afterLock(List<Runnable> dropped, boolean sweep) {
        dropped.forEach(Runnable::run);
        if (sweep) {
            sweepStore();
        }
    }

    // the gate of a host, from what the store keeps of it, or as the run starts it
    private Gate made(String host, HostRules rules, int places, LimitSettings settings, Optional<StoredHost> kept) {
        if (kept.isEmpty()) {
            return new Gate(host, rules, places, settings, seeds.split(), clocks);
        }
        StoredHost state = kept.get();
        Gate gate = new Gate(host, rules, places, settings, seeds.split(), clocks, learned(state),
                state.block() == null ? "" : state.block().reason());
        gate.restore(state.spent().stream().map(Spending.Kept::of).toList(),
                state.holdUntil() == null ? Long.MIN_VALUE : state.holdUntil().toEpochMilli());
        return gate;
    }

    // drops the gates idle for the time: on a shared store each has its lease given back, else each is handed to be
    // written if it learned something since it was last written; holds the registry's monitor, and calls no store,
    // giving what is to be done after it
    private List<Runnable> dropIdle(Duration idle) {
        List<Runnable> after = new ArrayList<>();
        HostStateStore into = store.get();
        Sharing on = sharing.get();
        Iterator<Gate> each = gates.values().iterator();
        while (each.hasNext()) {
            Gate gate = each.next();
            if (gate.idle(idle)) {
                if (on != null) {
                    releasing.add(gate.host());
                    after.add(() -> releaseDropped(gate, into, on));
                } else {
                    Gate.Keep keep = gate.toKeep(false, 0);
                    if (keep != null) {
                        Pending write = new Pending(stored(keep), into);
                        pending.put(gate.host(), write);
                        after.add(() -> writeHanded(gate.host(), write));
                    }
                }
                each.remove();
            }
        }
        return after;
    }

    // gives a dropped gate's lease back, outside the registry's monitor, and then lets a join of its host go on
    private void releaseDropped(Gate gate, HostStateStore into, Sharing on) {
        try {
            release(gate, into, on, true);
        } finally {
            synchronized (this) {
                releasing.remove(gate.host());
                notifyAll();
            }
        }
    }

    // writes a state handed to be written, outside the registry's monitor, and then forgets it was handed
    private void writeHanded(String host, Pending write) {
        try {
            write.into().save(host, write.state());
        } catch (RuntimeException e) {
            failed("The state of the host {} is not written to the store: the limiter continues in memory ({})",
                    host, e);
        } finally {
            done(host, write);
        }
    }

    private synchronized void done(String host, Pending write) {
        pending.remove(host, write);
        written++;
    }

    /**
     * What the registry holds for one host now: its gate, or else what the store keeps of it.
     *
     * @param host the host, in any case
     * @return its state, or empty when the registry has no gate for it and the store keeps nothing of it
     */
    public Optional<HostState> host(String host) {
        return host(host, false);
    }

    /**
     * What the registry holds for one host now, as {@link #host(String)} does, and, when the store is shared and the
     * host has budgets of units in force, what the store keeps of them: the count and the allotments of the other
     * instances ({@link HostState.Kept}), by one read of the host's units key. The read renews, grants and counts
     * nothing, and a read that fails is counted and logged as every failure of the store is, and shown as not read:
     * the limiter itself goes on as it did.
     *
     * @param host   the host, in any case
     * @param shares whether to read how the budgets are shared
     * @return its state, or empty when the registry has no gate for it and the store keeps nothing of it
     */
    public Optional<HostState> host(String host, boolean shares) {
        Optional<Gate> gate = gate(host);
        if (gate.isPresent()) {
            return gate.map(Gate::state).map(state -> shared(state, shares));
        }
        Pending handed = handed(lower(host));
        return (handed != null ? fresh(handed.state()) : read(lower(host), false))
                .map(state -> shared(view(lower(host), state), false));
    }

    /**
     * Ends the block in force of a host now, as its cool-down would: the next attempt probes it at 1 at once; and a hold
     * of its budgets (a long {@code Retry-After}), so the next attempt probes whether the quota is still spent. A block
     * or a hold the store keeps of a host the registry has no gate for is ended in the store; on a shared store, the
     * block is ended in the host's budget too, and the other instances end it at their next renewal. Logged at INFO, by
     * the host's name alone.
     *
     * @param host the host, in any case
     * @return whether a block or a hold was in force and is ended; {@code false} also when the registry holds nothing
     * for the host
     * @throws IllegalStateException when the block kept of a host without a gate, or the block of a shared budget,
     *                               cannot be ended in the store
     */
    public boolean clearBlock(String host) {
        String key = lower(host);
        Sharing on = sharing.get();
        if (on != null) {
            return clearShared(on, key);
        }
        boolean cleared = clear(key);
        if (cleared) {
            LOG.info("The block or hold of the host {} is cleared: its next attempt probes it", key);
        }
        return cleared;
    }

    // ends the block of a host in this instance's gate and in the shared store, where the other instances clear it at
    // their next renewal
    private boolean clearShared(Sharing on, String host) {
        Gate gate;
        synchronized (this) {
            gate = gates.get(host);
        }
        boolean cleared = gate != null && gate.clearBlock();
        Instant now = clocks.wall().instant();
        AtomicBoolean inStore = new AtomicBoolean();
        HostStateStore into = store.get();
        try {
            into.update(on.key(host), budget -> {
                inStore.set(budget.state() != null && budget.state().blockedAt(now));
                return Leases.cleared(budget, now);
            });
            // and a hold of the host's units, which the other instances take at their next renewal
            into.update(Allotments.key(host), budget -> {
                StoredHost units = budget.state();
                if (units == null || units.holdUntil() == null || !units.holdUntil().isAfter(now)) {
                    return new Budget(null, budget.leases());
                }
                inStore.set(true);
                return new Budget(units.withoutHold().writtenAt(now), budget.leases());
            });
        } catch (RuntimeException e) {
            failures.incrementAndGet();
            throw new IllegalStateException("The block of the host " + host + " cannot be ended in the store "
                    + into.name(), e);
        }
        if (cleared || inStore.get()) {
            LOG.info("The block or hold of the host {} is cleared, for every instance: its next attempt probes it",
                    host);
            return true;
        }
        return false;
    }

    // ends the block of a host: in its gate, or else in what the store keeps, handed to be written so that a gate made
    // meanwhile starts from it
    private boolean clear(String host) {
        while (true) {
            Gate gate;
            Pending handed;
            long seen;
            synchronized (this) {
                gate = gates.get(host);
                handed = pending.get(host);
                seen = written;
                // under the registry's monitor, so a drop of the gate hands its state before or after the clear
                if (gate != null && !gate.clearBlock()) {
                    return false;
                }
            }
            if (gate != null) {
                write(gate, true, 0);
                return true;
            }
            Instant now = clocks.wall().instant();
            Optional<StoredHost> kept = handed != null ? fresh(handed.state()) : read(host, false);
            if (kept.isEmpty() || !kept.get().blockedAt(now) && !heldAt(kept.get(), now)) {
                return false;
            }
            Pending write;
            synchronized (this) {
                if (gates.containsKey(host) || pending.get(host) != handed || (handed == null && written != seen)) {
                    // a gate was made, or a write of the host was handed or done, since it was read: look again
                    continue;
                }
                write = new Pending(kept.get().withoutBlock().withoutHold().writtenAt(now), store.get());
                pending.put(host, write);
            }
            try {
                write.into().save(host, write.state());
                return true;
            } catch (RuntimeException e) {
                failures.incrementAndGet();
                throw new IllegalStateException("The block of the host " + host + " cannot be ended in the store "
                        + write.into().name(), e);
            } finally {
                done(host, write);
            }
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
        Optional<HostState> kept = host(host);
        return kept.map(state -> new HostPreview(host, caps, null, rules.signals(), state))
                .orElseGet(() -> new HostPreview(host, caps, rules.start(places), rules.signals(), null));
    }

    private synchronized Optional<Gate> gate(String host) {
        return Optional.ofNullable(gates.get(lower(host)));
    }

    private synchronized Pending handed(String host) {
        return pending.get(host);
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
        return hosts(false);
    }

    /**
     * What the registry holds for each host it has a gate for now, as {@link #hosts()} does, and, when the store is
     * shared, how each host's budgets are shared ({@link #host(String, boolean)}): one read of the store for each
     * host with a budget in force, never one for each budget.
     *
     * @param shares whether to read how the budgets are shared
     * @return the states
     */
    public List<HostState> hosts(boolean shares) {
        List<Gate> all;
        synchronized (this) {
            all = new ArrayList<>(gates.values());
        }
        return all.stream().map(Gate::state).sorted(Comparator.comparing(HostState::host))
                .map(state -> shared(state, shares)).toList();
    }

    /**
     * What the store keeps of each host the registry has no gate for now, by host name: each marked as kept. A state
     * the store keeps in a form this dc does not read is left out (and logged once per host in the process). On a
     * shared store, only the budgets of this instance's egress.
     *
     * @return the states
     */
    public List<HostState> kept() {
        Set<String> inMemory;
        synchronized (this) {
            inMemory = new HashSet<>(gates.keySet());
        }
        HostStateStore from = store.get();
        List<String> names;
        try {
            names = from.hosts();
        } catch (RuntimeException e) {
            failed("The hosts of the store {} cannot be listed: {}", from.name(), e);
            return List.of();
        }
        List<HostState> kept = new ArrayList<>();
        Sharing on = sharing.get();
        for (String name : names) {
            if (Allotments.units(name)) {
                // the units of a host's budgets: no host
                continue;
            }
            String host = on == null ? name : on.host(name);
            if (host != null && !inMemory.contains(host)) {
                read(host, false).ifPresent(state -> kept.add(shared(view(host, state), false)));
            }
        }
        return kept;
    }

    /**
     * The store in use, as the health shows it: its name, the hosts it keeps (counted, not read), the reads and writes
     * of it that failed since the registry was made, and how this instance shares through it.
     *
     * @return the store's state
     */
    public StoreState store() {
        HostStateStore from = store.get();
        int count;
        try {
            count = from.count();
        } catch (RuntimeException e) {
            failed("The hosts of the store {} cannot be counted: {}", from.name(), e);
            count = -1;
        }
        List<Gate> all;
        synchronized (this) {
            all = new ArrayList<>(gates.values());
        }
        int fallback = (int) all.stream().filter(gate -> gate.share().fallback()).count();
        Sharing on = sharing.get();
        return new StoreState(from.name(), count, failures.get(), on != null, on == null || !unreachable.get(),
                fallback, on == null ? "" : on.egress());
    }

    /**
     * The host state store as the health shows it.
     *
     * @param name      the store's name, such as {@code local}
     * @param hosts     the hosts it keeps, or -1 when they cannot be counted
     * @param failures  the reads and writes of it that failed
     * @param shared    whether instances of dc share it, and so the budget of each host
     * @param reachable whether its last read or write succeeded, as far as the leases go ({@code true} when it is not
     *                  shared)
     * @param fallback  the hosts this instance holds the safe share of, its lease not renewed
     * @param egress    the egress of this instance, or empty
     */
    public record StoreState(String name, int hosts, long failures, boolean shared, boolean reachable, int fallback,
                             String egress) {
    }

    /**
     * Gives the registry a store to keep what it learns in, in place of the one it has, until the store is released:
     * the hosts it has a gate for are written to it as they change, the hosts it makes a gate for are read from it.
     * The store is swept of the hosts not written for twice the forget time. A store given twice (two servers on one
     * store in one JVM) is in use until it is released twice. A shared store is shared with the standard sharing.
     *
     * @param given  the store
     * @param forget how long after its last block a ceiling rises again ({@code data.collector.limits.forget}, read
     *               with {@link LimitSettings#forget(String)}): it holds for what the store keeps from now on
     */
    public void useStore(HostStateStore given, Duration forget) {
        useStore(given, forget, Sharing.STANDARD);
    }

    /**
     * Gives the registry a store, as {@link #useStore(HostStateStore, Duration)} does, with how it shares the budgets
     * of its hosts when the store is shared: then its leases are renewed on a thread of its own.
     *
     * @param given   the store
     * @param forget  how long after its last block a ceiling rises again
     * @param sharing the egress and the lease period
     */
    public void useStore(HostStateStore given, Duration forget, Sharing sharing) {
        Thread stopped;
        HostStateStore before;
        Sharing was;
        List<Gate> leased;
        synchronized (this) {
            before = store.get();
            was = this.sharing.get();
            this.given.addLast(given);
            this.sharings.put(given, sharing);
            this.store.set(given);
            this.forget = forget;
            storeSweptNanos = clocks.now();
            stopped = renewer;
            renewer = null;
            leased = share(given, was);
        }
        stop(stopped);
        giveBack(leased, before, was);
        sweepStore();
    }

    // shares the budgets through a store when it is shared, renewing on a thread of its own; when the store shared
    // before is left for one that is not, every gate takes the whole budget at once (no share of the old store holds
    // it back) and the gates that held a lease are given, to give their leases back after the lock; holds the
    // registry's lock and calls no store
    private List<Gate> share(HostStateStore into, Sharing was) {
        Sharing on = into.shared() ? sharings.getOrDefault(into, Sharing.STANDARD) : null;
        this.sharing.set(on);
        unreachable.set(false);
        List<Gate> leased = List.of();
        if (was != null && on == null) {
            leased = new ArrayList<>(gates.values());
            gates.values().forEach(gate -> gate.share(Share.WHOLE, new ArrayList<>()));
        }
        if (on != null) {
            Thread thread = Thread.ofPlatform().daemon(true).name("dc-host-leases").unstarted(() -> renewing(on));
            renewer = thread;
            thread.start();
        }
        return leased;
    }

    // gives the leases of gates back to a shared store this registry no longer uses, best effort and outside the
    // registry's lock: a lease that cannot be given back expires; one WARN for those, with their number alone
    private void giveBack(List<Gate> leased, HostStateStore into, Sharing on) {
        if (on == null || leased.isEmpty()) {
            return;
        }
        int kept = 0;
        String failure = "";
        for (Gate gate : leased) {
            try {
                release(gate, into, on, false);
            } catch (RuntimeException e) {
                failures.incrementAndGet();
                kept++;
                failure = e.getClass().getSimpleName();
            }
        }
        if (kept > 0 && LOG.isWarnEnabled()) {
            LOG.warn("{} leases on the host state store {} were not released: they expire ({})", kept,
                    into.name(), failure);
        }
    }

    /**
     * Shares the budgets of the hosts on a shared store without a thread of its own: a test renews the leases with
     * {@link #renewDue()} on its own clock.
     *
     * @param given   the store, shared
     * @param forget  how long after its last block a ceiling rises again
     * @param sharing the egress and the lease period
     */
    synchronized void shareWithoutRenewer(HostStateStore given, Duration forget, Sharing sharing) {
        this.given.addLast(given);
        this.sharings.put(given, sharing);
        this.store.set(given);
        this.forget = forget;
        this.sharing.set(sharing);
    }

    // renews the leases due until the thread is interrupted
    private void renewing(Sharing on) {
        long pause = Math.clamp(on.lease().toMillis() / 10, 10, 1_000);
        while (!Thread.currentThread().isInterrupted()) {
            try {
                renewDue();
            } catch (RuntimeException e) {
                LOG.warn("The leases of the hosts were not renewed: {}", e.getClass().getSimpleName());
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // stops a thread that renews the leases, and waits for it; never under the registry's lock, which it takes. An
    // interrupt is kept and set again once the thread has ended: set at once, it would make each join() throw at once
    @SuppressWarnings("java:S2142")
    private static void stop(Thread thread) {
        if (thread == null) {
            return;
        }
        thread.interrupt();
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Renews every lease that is due: a lease period after it was last renewed or tried, or a second after when its
     * share holds an attempt back. Outside the registry's lock; one renewal of a gate at a time.
     */
    void renewDue() {
        Sharing on = sharing.get();
        if (on == null) {
            return;
        }
        List<Gate> all;
        synchronized (this) {
            all = new ArrayList<>(gates.values());
        }
        long lease = on.lease().toNanos();
        for (Gate gate : all) {
            if (gate.leaseDue(lease)) {
                renew(gate);
            }
        }
    }

    // renews the lease of a gate: its report written with it, its share and the budget's block taken; a renewal that
    // fails drops it to its safe share
    private void renew(Gate gate) {
        Sharing on = sharing.get();
        if (on == null) {
            return;
        }
        ReentrantLock writing = gate.writing();
        writing.lock();
        try {
            Gate.Report report = gate.beginRenewal();
            Leases.Report lease = leaseReport(report);
            Instant now = clocks.wall().instant();
            Leases.Renewed renewed = lease(store.get(), on, gate.host(),
                    budget -> Leases.renew(budget, lease, now, on.lease(), forget));
            List<Gate.Change> told = new ArrayList<>();
            if (sharing.get() == null) {
                // the store was left for one that is not shared meanwhile: the whole budget, as every gate has
                gate.share(Share.WHOLE, told);
                gate.shareUnits(false);
            } else if (renewed == null) {
                gate.fallback(told);
            } else {
                gate.renewed(renewed.share(), renewed.budget().state(), report.blocks(), told);
            }
            logged(gate.host(), told);
            if (sharing.get() != null) {
                gate.shareUnits(true);
                if (gate.unitsDue()) {
                    units(gate, on);
                }
            }
        } finally {
            writing.unlock();
        }
    }

    // renews the lease of a gate on its host's units, holding the gate's writing lock: what it spent reported, its
    // allotments, the count of every instance and a hold taken; a renewal that fails leaves its allotments
    private void units(Gate gate, Sharing on) {
        HostStateStore into = store.get();
        Spending.Units report = gate.beginUnits();
        Allotments.Report units = new Allotments.Report(instance, report);
        Instant now = clocks.wall().instant();
        AtomicReference<Allotments.Renewed> renewed = new AtomicReference<>();
        AtomicReference<RuntimeException> broken = new AtomicReference<>();
        UnaryOperator<Budget> renewal = budget -> {
            try {
                Allotments.Renewed one = Allotments.renew(budget, units, now, on.lease());
                renewed.set(one);
                return one.budget();
            } catch (RuntimeException e) {
                // dc's own failure, not the store's: what the store keeps stays as it is
                broken.set(e);
                return budget;
            }
        };
        try {
            into.update(Allotments.key(gate.host()), renewal);
        } catch (RuntimeException e) {
            gate.unitsFailed();
            unreachable(into, e);
            return;
        }
        reached(into);
        if (broken.get() != null) {
            gate.unitsFailed();
            failures.incrementAndGet();
            LOG.error("The allotments of the units of the host {} cannot be renewed: its last allotments are valid"
                    + " until they expire ({})", gate.host(), broken.get().getClass().getSimpleName());
            return;
        }
        gate.unitsRenewed(report, renewed.get());
    }

    // gives the lease of a gate back to a store, what it learned written with it, and its lease on the host's units
    // with what it spent; it reads the gate and changes nothing of it but its sharing of units once it is given back,
    // so a gate still in use goes on as it is. In an outage's way (counted, logged once per outage), or else throwing
    // what the store threw
    private void release(Gate gate, HostStateStore into, Sharing on, boolean outage) {
        ReentrantLock writing = gate.writing();
        writing.lock();
        try {
            Leases.Report lease = leaseReport(gate.snapshot());
            Instant now = clocks.wall().instant();
            Function<Budget, Leases.Renewed> change = budget -> new Leases.Renewed(
                    Leases.release(budget, lease, now, forget), Share.WHOLE);
            if (outage) {
                lease(into, on, gate.host(), change);
            } else {
                into.update(on.key(gate.host()), budget -> change.apply(budget).budget());
            }
            if (gate.unitsLeased()) {
                Allotments.Report units = new Allotments.Report(instance, gate.unitsSnapshot());
                UnaryOperator<Budget> giveBack = budget -> Allotments.release(budget, units, now);
                if (outage) {
                    try {
                        into.update(Allotments.key(gate.host()), giveBack);
                        gate.unitsReleased();
                    } catch (RuntimeException e) {
                        unreachable(into, e);
                    }
                } else {
                    into.update(Allotments.key(gate.host()), giveBack);
                    gate.unitsReleased();
                }
            }
        } finally {
            if (sharing.get() == null) {
                // left for a store that is not shared: the whole of every budget
                gate.shareUnits(false);
            }
            writing.unlock();
        }
    }

    // a gate's report as this instance's report to its lease
    private Leases.Report leaseReport(Gate.Report report) {
        return new Leases.Report(instance, report.used(), report.inFlight(), report.wants(), report.atOnce(),
                report.spacing(), stored(report.keep()), report.newBlock());
    }

    // one renewal or release of a lease on a host's budget in the store, in its transaction: what it gave, or null
    // when the store failed, which starts an outage (logged once) or goes on with one
    private Leases.Renewed lease(HostStateStore into, Sharing on, String host,
                                 Function<Budget, Leases.Renewed> change) {
        AtomicReference<Leases.Renewed> renewed = new AtomicReference<>();
        try {
            into.update(on.key(host), budget -> {
                Leases.Renewed one = change.apply(budget);
                renewed.set(one);
                return one.budget();
            });
        } catch (RuntimeException e) {
            unreachable(into, e);
            return null;
        }
        reached(into);
        return renewed.get();
    }

    // the shared store failed: counted, and the first failure of an outage logged
    private void unreachable(HostStateStore into, RuntimeException e) {
        failures.incrementAndGet();
        if (unreachable.compareAndSet(false, true)) {
            LOG.warn("The shared host state store {} cannot be reached: each host of this instance keeps the safe"
                    + " share, one request at a time, and spends what is left of its allotments of units, until its"
                    + " lease is renewed ({})", into.name(), e.getClass().getSimpleName());
        }
    }

    // the shared store was reached: the end of an outage logged
    private void reached(HostStateStore into) {
        if (unreachable.compareAndSet(true, false) && LOG.isInfoEnabled()) {
            LOG.info("The shared host state store {} is reachable again: the leases are renewed", into.name());
        }
    }

    // logs what a renewal decided for a gate, by the host's name alone: it has no run to tell it to
    private static void logged(String host, List<Gate.Change> changes) {
        for (Gate.Change change : changes) {
            switch (change) {
                case Gate.Change.Limit(var from, var to, var why, _) -> LOG.debug("The concurrency limit of {} is {},"
                        + " was {}: {}", host, to, from, why);
                case Gate.Change.Pause(var lasts, var why) -> LOG.info("The host {} is paused for {} ms: {}", host,
                        lasts.toMillis(), why);
                case Gate.Change.Blocked(var why, _) -> LOG.info("The host {} blocked dc: {}", host, why);
                case Gate.Change.Window _, Gate.Change.BudgetEnded _, Gate.Change.BudgetWait _, Gate.Change.Held _ -> {
                    // never on a renewal: the windows it ends wait in the controller for a run to tell them to, and a
                    // budget ends a run's work only as an attempt of the run waits
                }
            }
        }
    }

    /**
     * This registry's id as an instance of dc on a shared store.
     *
     * @return the id
     */
    String instance() {
        return instance;
    }

    /**
     * Releases a store given: when it is no longer given, what every gate learned since it was written is written to
     * it (on a shared store, each lease is given back with it), the gates no run uses are dropped (the next store
     * keeps what it keeps of them), and the store given before, or the one in memory, is in use. The store itself is
     * not closed.
     *
     * @param released the store
     */
    public void releaseStore(HostStateStore released) {
        Thread stopped;
        synchronized (this) {
            if (store.get() != released || given.stream().filter(one -> one == released).count() != 1) {
                given.removeLastOccurrence(released);
                return;
            }
            stopped = renewer;
            renewer = null;
        }
        stop(stopped);
        List<Gate> toRelease = new ArrayList<>();
        List<Map.Entry<String, StoredHost>> toWrite = new ArrayList<>();
        Sharing on;
        synchronized (this) {
            if (!given.removeLastOccurrence(released) || store.get() != released) {
                return;
            }
            on = sharing.get();
            for (Gate gate : gates.values()) {
                if (on != null) {
                    toRelease.add(gate);
                } else {
                    Gate.Keep keep = gate.toKeep(false, 0);
                    if (keep != null) {
                        toWrite.add(Map.entry(gate.host(), stored(keep)));
                    }
                }
            }
            gates.values().removeIf(gate -> gate.idle(Duration.ZERO));
            sharings.remove(released);
            store.set(given.isEmpty() ? memory : given.peekLast());
            // a store that is not shared next: every gate takes the whole budget at once, its freeze ended
            share(store.get(), on);
        }
        giveBack(toRelease, released, on);
        for (Map.Entry<String, StoredHost> each : toWrite) {
            try {
                released.save(each.getKey(), each.getValue());
            } catch (RuntimeException e) {
                failed("The state of the host {} is not written to the store released: {}", each.getKey(), e);
            }
        }
    }

    /**
     * Writes what a gate learned, after an answer: at once on a block, else when it changed and was last written at
     * least {@link #WRITE_EVERY} ago; on a shared store, what it learned goes with each renewal, and a block renews at
     * once. Outside the gate's lock and the registry's; never throws.
     *
     * @param gate    the gate
     * @param blocked whether the answer made a block
     */
    void answered(Gate gate, boolean blocked) {
        if (sharing.get() == null) {
            write(gate, blocked, WRITE_EVERY.toNanos());
        } else if (blocked) {
            // a block at once, so the others see it at their next renewal
            renew(gate);
        }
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
            HostStateStore into = store.get();
            try {
                into.save(gate.host(), stored(keep));
            } catch (RuntimeException e) {
                failed("The state of the host {} is not written to the store: the limiter continues in memory ({})",
                        gate.host(), e);
            }
        } finally {
            writing.unlock();
        }
    }

    // what the store keeps of a host (on a shared store, its budget's state), fresh; a host not written for twice the
    // forget time, with no block in force, is nothing, and is forgotten when asked; never under the registry's monitor
    private Optional<StoredHost> read(String host, boolean forgetStale) {
        HostStateStore from = store.get();
        String key = key(host);
        Optional<StoredHost> loaded;
        try {
            loaded = from.load(key);
        } catch (RuntimeException e) {
            failed("The kept state of the host {} cannot be read: the limiter starts it from nothing ({})", host, e);
            return Optional.empty();
        }
        if (loaded.isEmpty()) {
            return loaded;
        }
        Optional<StoredHost> fresh = fresh(loaded.get());
        if (fresh.isEmpty() && forgetStale) {
            try {
                from.delete(key);
            } catch (RuntimeException e) {
                failed("The stale state of the host {} cannot be forgotten: {}", host, e);
            }
        }
        return fresh;
    }

    // a state kept, fresh: a block past its time dropped (its count kept), a ceiling past the forget time dropped; a
    // host not written for twice the forget time, with no block, no hold and no units that still count, is nothing
    private Optional<StoredHost> fresh(StoredHost state) {
        Instant now = clocks.wall().instant();
        boolean blocked = state.blockedAt(now);
        boolean kept = state.keptUntil().map(until -> until.isAfter(now)).orElse(false);
        if (!kept && state.written().isBefore(before(now, forget.multipliedBy(2)))) {
            return Optional.empty();
        }
        StoredHost fresh = blocked ? state : state.withoutBlock();
        if (fresh.ceiling() != null && !blocked
                && (fresh.lastBlock() == null || !fresh.lastBlock().isAfter(before(now, forget)))) {
            fresh = fresh.withoutCeiling();
        }
        return Optional.of(fresh);
    }

    // the key of a host in the store: its name, or its budget key (with the egress) when the store is shared
    private String key(String host) {
        Sharing on = sharing.get();
        return on == null ? host : on.key(host);
    }

    // never under the registry's monitor
    private void sweepStore() {
        Instant now = clocks.wall().instant();
        HostStateStore from = store.get();
        try {
            int forgotten = from.deleteStale(before(now, forget.multipliedBy(2)), now);
            if (forgotten > 0) {
                LOG.info("The host state store forgot {} hosts not written for twice the forget time", forgotten);
            }
        } catch (RuntimeException e) {
            failed("The store {} cannot be swept: {}", from.name(), e);
        }
    }

    // whether a state holds a hold of its budgets in force at a time
    private static boolean heldAt(StoredHost state, Instant now) {
        return state.holdUntil() != null && state.holdUntil().isAfter(now);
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
                state.baseline() == null ? -1 : state.baseline().toNanos(), block,
                Math.max(state.blocks(), kept == null ? 0 : kept.count()),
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
                Math.max(0, learned.blocks()), learned.blocked() ? clocks.wallOf(learned.lastBlockNanos()) : null,
                clocks.wall().instant(), keep.spent().stream().map(Spending.Kept::spent).toList(),
                keep.holdUntil() == Long.MIN_VALUE ? null : Instant.ofEpochMilli(keep.holdUntil()));
    }

    // a host's state with how its budgets are shared, when the store is shared: this instance's egress, and, when asked
    // and the host has a budget in force, what the store keeps of them, by one read that changes nothing (never under
    // the registry's monitor)
    private HostState shared(HostState state, boolean read) {
        Sharing on = sharing.get();
        if (on == null) {
            return state;
        }
        if (!read || state.budgets().isEmpty()) {
            return withShared(state, new HostState.Shared(on.egress(), null), state.budgets());
        }
        Budget kept;
        try {
            kept = store.get().read(Allotments.key(state.host()));
        } catch (RuntimeException e) {
            failed("The shares of the units of the host {} cannot be read: {}", state.host(), e);
            return withShared(state, new HostState.Shared(on.egress(), false), state.budgets());
        }
        Instant now = clocks.wall().instant();
        try {
            List<HostState.BudgetState> budgets = new ArrayList<>();
            for (HostState.BudgetState budget : state.budgets()) {
                budgets.add(withKept(budget, keptOf(kept, budget, now)));
            }
            return withShared(state, new HostState.Shared(on.egress(), true), budgets);
        } catch (RuntimeException e) {
            // what the store keeps does not fit a window of this dc: shown as not read
            failed("The shares of the units of the host {} cannot be read: {}", state.host(), e);
            return withShared(state, new HostState.Shared(on.egress(), false), state.budgets());
        }
    }

    private static HostState withShared(HostState state, HostState.Shared shared, List<HostState.BudgetState> budgets) {
        return new HostState(state.host(), state.limit(), state.inFlight(), state.waiting(), state.spacing(),
                state.pause(), state.block(), state.runs(), state.ended(), state.ceiling(), state.stored(),
                state.share(), state.instances(), state.fallback(), budgets, shared);
    }

    private static HostState.BudgetState withKept(HostState.BudgetState budget, HostState.Kept kept) {
        return new HostState.BudgetState(budget.window(), budget.fixed(), budget.units(), budget.spent(),
                budget.left(), budget.renewsIn(), budget.sourceLeft(), budget.heldFor(), budget.total(),
                budget.allotment(), kept);
    }

    // what the host's units key holds of one budget's window now: the count of every instance, the units of allotments
    // whose lease ended (the next renewal counts them as spent), and the live allotments of the other instances
    private HostState.Kept keptOf(Budget kept, HostState.BudgetState budget, Instant now) {
        UnitWindow window = new UnitWindow(budget.window(), budget.fixed());
        Spending.Key key = new Spending.Key(budget.window(), budget.fixed());
        if (kept.state() != null) {
            for (Spent spent : kept.state().spent()) {
                Spending.Kept each = Spending.Kept.of(spent);
                if (each.key().equals(key)) {
                    window.restore(each.buckets());
                }
            }
        }
        long counted = window.spent(now.toEpochMilli());
        long ended = 0;
        long held = 0;
        long othersGranted = 0;
        int others = 0;
        for (Lease lease : kept.leases()) {
            for (Allotment one : lease.allotments()) {
                if (!one.window().equals(budget.window()) || one.fixed() != budget.fixed()) {
                    continue;
                }
                if (!lease.liveAt(now)) {
                    ended = Spending.plus(ended, one.granted());
                    continue;
                }
                held = Spending.plus(held, one.granted());
                if (!lease.instance().equals(instance)) {
                    others++;
                    othersGranted = Spending.plus(othersGranted, one.granted());
                }
            }
        }
        long taken = Spending.plus(Spending.plus(counted, ended), held);
        return new HostState.Kept(counted, ended, others, othersGranted, Math.max(0, budget.units() - taken));
    }

    // what the store keeps of a host, as the health shows it: nothing in flight, no run
    private HostState view(String host, StoredHost state) {
        Instant now = clocks.wall().instant();
        StoredHost.Block block = state.block();
        HostState.BlockState blocked = block == null || !block.until().isAfter(now) ? null
                : new HostState.BlockState(block.why(), Duration.between(now, block.until()), block.count());
        return new HostState(host, state.limit(), 0, 0, Duration.ZERO, Duration.ZERO, blocked, 0, 0,
                state.ceiling(), true, null, 0, false, List.of(), null);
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
    public void clear() {
        HostStateStore from;
        synchronized (this) {
            gates.values().removeIf(gate -> gate.idle(Duration.ZERO));
            from = store.get();
        }
        from.hosts().forEach(from::delete);
    }
}
