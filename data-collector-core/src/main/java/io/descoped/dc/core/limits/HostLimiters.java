package io.descoped.dc.core.limits;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.function.LongSupplier;

/**
 * The limiters of the hosts dc reaches, by host name in lower case (the budget key; scheme and port do not make
 * another host): one {@link Gate} per host, shared by every run that uses this registry. The server's tasks share one
 * registry for the JVM ({@link #shared()}), so a host is pressed by all of them together as by one; a worker built
 * alone has a registry of its own, unless it is told to share the JVM's.
 * <p>
 * Memory is bounded: a host that no run uses and no attempt is at is dropped once it has been idle for the
 * {@code idle} of the settings ({@code data.collector.limits.idle}, 10 minutes); the next run that reaches it starts
 * it again from what that run declares. A gate is made with the settings of the run that reaches its host first; the
 * server's tasks all have the server's configuration.
 */
public final class HostLimiters {

    private static final HostLimiters SHARED = new HostLimiters();
    private static final Logger LOG = LoggerFactory.getLogger(HostLimiters.class);
    // how often the registry looks for idle hosts, at most
    private static final long SWEEP_NANOS = Duration.ofSeconds(1).toNanos();

    private final LongSupplier clock;
    private final Map<String, Gate> gates = new LinkedHashMap<>();
    private final SplittableRandom seeds = new SplittableRandom();
    private long sweptNanos;

    /**
     * A registry of its own, on {@code System.nanoTime()}.
     */
    public HostLimiters() {
        this(System::nanoTime);
    }

    HostLimiters(LongSupplier clock) {
        this.clock = clock;
        this.sweptNanos = clock.getAsLong();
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
     * Joins a run to the gate of a host, made when no gate holds it; idle gates are dropped first.
     *
     * @param host     the host, in lower case
     * @param run      the run
     * @param rules    what the run's text says of the host: its caps, and the start of a gate made for it
     * @param places   the run's places
     * @param settings the run's settings
     * @param tell     what the gate decided
     * @return the gate
     */
    synchronized Gate join(String host, Object run, HostRules rules, int places, LimitSettings settings,
                           List<Gate.Change> tell) {
        long now = clock.getAsLong();
        if (now - sweptNanos >= SWEEP_NANOS) {
            sweptNanos = now;
            gates.values().removeIf(gate -> gate.idle(settings.idle()));
        }
        Gate gate = gates.computeIfAbsent(host, _ -> new Gate(host, rules, places, settings, seeds.split(), clock));
        gate.register(run, rules.caps(), places, settings, tell);
        return gate;
    }

    /**
     * What the registry holds for one host now.
     *
     * @param host the host, in any case
     * @return its state, or empty when the registry has no gate for it
     */
    public Optional<HostState> host(String host) {
        return gate(host).map(Gate::state);
    }

    /**
     * Ends the block in force of a host now, as its cool-down would: the next attempt probes it at 1 at once. Logged
     * at INFO, by the host's name alone.
     *
     * @param host the host, in any case
     * @return whether a block was in force and is ended; {@code false} also when the registry has no gate for the host
     */
    public boolean clearBlock(String host) {
        boolean cleared = gate(host).map(Gate::clearBlock).orElse(false);
        if (cleared) {
            LOG.info("The block of the host {} is cleared: its next attempt probes it", host.toLowerCase(Locale.ROOT));
        }
        return cleared;
    }

    /**
     * The limits that would hold for a host if a run that says these rules of it joined it now: the caps combined
     * with those of the runs on it, where a gate made for it would start when the registry has none, how the run would
     * read its answers, and what the registry holds for it.
     *
     * @param host   the host, in lower case
     * @param rules  what the run's text says of it
     * @param places the run's places
     * @return the limits
     */
    public HostPreview preview(String host, HostRules rules, int places) {
        Optional<Gate> gate = gate(host);
        if (gate.isEmpty()) {
            return new HostPreview(host, Gate.combined(List.of(rules.caps()), List.of(Math.max(1, places))),
                    rules.start(places), rules.signals(), null);
        }
        return new HostPreview(host, gate.get().combinedWith(rules.caps(), places), null, rules.signals(),
                gate.get().state());
    }

    private synchronized Optional<Gate> gate(String host) {
        return Optional.ofNullable(gates.get(host.toLowerCase(Locale.ROOT)));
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
     * What the registry holds for each host now, by host name.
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
     * Forgets every host that no run uses and no attempt is at, whatever it learned: a test starts from nothing.
     */
    public synchronized void clear() {
        gates.values().removeIf(gate -> gate.idle(Duration.ZERO));
    }
}
