package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
     * @param caps     the run's caps for the host
     * @param places   the run's places
     * @param settings the run's settings
     * @param tell     what the gate decided
     * @return the gate
     */
    synchronized Gate join(String host, Object run, Caps caps, int places, LimitSettings settings,
                           List<Gate.Change> tell) {
        long now = clock.getAsLong();
        if (now - sweptNanos >= SWEEP_NANOS) {
            sweptNanos = now;
            gates.values().removeIf(gate -> gate.idle(settings.idle()));
        }
        Gate gate = gates.computeIfAbsent(host, _ -> new Gate(host, caps, places, settings, seeds.split(), clock));
        gate.register(run, caps, places, settings, tell);
        return gate;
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
