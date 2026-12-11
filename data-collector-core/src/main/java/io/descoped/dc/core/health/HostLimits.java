package io.descoped.dc.core.health;

import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.core.executor.HostStatus;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostState;
import io.descoped.dc.core.limits.LimitSettings;
import io.descoped.dc.core.limits.Sharing;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The host limiter of the JVM, which the server's tasks share, as an operator sees it and acts on it: each host's
 * state by its name alone ({@link HostStatus}), the hosts its store keeps, the block of a host
 * cleared, and the store the server gives it. No URL, no header and no body.
 */
public final class HostLimits {

    private HostLimits() {
    }

    /**
     * Each host the limiter holds now, and each host its store keeps that it has no gate for (marked as stored), by
     * name. What this instance holds of its budgets is shown; the store is not read for the shares of the other
     * instances (the health reads it for each probe).
     *
     * @return the hosts
     */
    public static List<HostStatus> hosts() {
        return hosts(false);
    }

    /**
     * Each host the limiter holds now, and each host its store keeps that it has no gate for (marked as stored), by
     * name, and, when the store is shared by instances of dc, how each host's budgets are shared: one read of the store
     * for each host with a budget in force, which renews, grants and counts nothing. A store that cannot be read for a
     * host leaves its shares out ({@link HostStatus.Sharing#read()} is {@code false}) and fails nothing.
     *
     * @param shares whether to read the shares from the store
     * @return the hosts
     */
    public static List<HostStatus> hosts(boolean shares) {
        List<HostState> all = new ArrayList<>(HostLimiters.shared().hosts(shares));
        all.addAll(HostLimiters.shared().kept());
        all.sort(Comparator.comparing(HostState::host));
        return all.stream().map(HostLimits::view).toList();
    }

    /**
     * One host.
     *
     * @param host the host's name, in any case
     * @return its state, or empty when the limiter holds nothing for it and its store keeps nothing of it
     */
    public static Optional<HostStatus> host(String host) {
        return host(host, false);
    }

    /**
     * One host, as {@link #hosts(boolean)} shows it.
     *
     * @param host   the host's name, in any case
     * @param shares whether to read the shares from the store
     * @return its state, or empty when the limiter holds nothing for it and its store keeps nothing of it
     */
    public static Optional<HostStatus> host(String host, boolean shares) {
        return HostLimiters.shared().host(host, shares).map(HostLimits::view);
    }

    /**
     * Ends the block in force of a host, as its cool-down would: the next attempt probes it at 1 at once. A block the
     * store keeps is ended there too. Logged at INFO.
     *
     * @param host the host's name, in any case
     * @return whether a block was in force and is ended
     * @throws IllegalStateException when a block kept of a host the limiter has no gate for cannot be ended in the
     *                               store
     */
    public static boolean clearBlock(String host) {
        return HostLimiters.shared().clearBlock(host);
    }

    /**
     * The key of the forget time in the configuration: how long after its last block a ceiling rises again.
     */
    public static final String FORGET = LimitSettings.FORGET;

    /**
     * Reads the forget time ({@code data.collector.limits.forget}) as a run reads it: the one reading of it.
     *
     * @param value the value, or {@code null} or blank when it is not set
     * @return the time: an ISO-8601 duration above zero, 7 days when it is not set
     * @throws IllegalArgumentException when it is not an ISO-8601 duration above zero; the message names the key,
     *                                  never the value
     */
    public static Duration forget(String value) {
        return LimitSettings.forget(value);
    }

    /**
     * Gives the limiter the store it keeps what it learns in, until it is released, and the forget time that holds
     * for what it keeps: the server's, which a run's settings never replace.
     *
     * @param store  the store
     * @param forget how long after its last block a ceiling rises again ({@code data.collector.limits.forget}, read
     *               with {@link #forget(String)})
     */
    public static void useStore(HostStateStore store, Duration forget) {
        HostLimiters.shared().useStore(store, forget);
    }

    /**
     * Gives the limiter the store it keeps what it learns in, until it is released, with how this instance shares the
     * budgets of its hosts when the store is shared by instances of dc: the egress it sends from, and how often it
     * renews its leases.
     *
     * @param store  the store
     * @param forget how long after its last block a ceiling rises again ({@code data.collector.limits.forget})
     * @param egress the egress ({@code data.collector.limits.egress}), or empty for the one egress of every instance
     * @param lease  how often a lease is renewed ({@code data.collector.limits.lease})
     * @throws IllegalArgumentException when the egress is not a name of letters, digits and {@code . _ : / -}, or the
     *                                  lease is not from a millisecond to an hour; the message names the key
     */
    public static void useStore(HostStateStore store, Duration forget, String egress, Duration lease) {
        HostLimiters.shared().useStore(store, forget, new Sharing(egress, lease));
    }

    /**
     * Releases the store given: what the limiter learned is written to it first, and the hosts no task uses are
     * dropped from memory. The store is not closed.
     *
     * @param store the store
     */
    public static void releaseStore(HostStateStore store) {
        HostLimiters.shared().releaseStore(store);
    }

    /**
     * The store the limiter keeps what it learns in, as the health shows it.
     *
     * @return its name, the hosts it keeps and the reads and writes of it that failed
     */
    public static HealthHostStateStoreResource.Store store() {
        HostLimiters.StoreState state = HostLimiters.shared().store();
        return new HealthHostStateStoreResource.Store(state.name(), state.hosts(), state.failures(), state.shared(),
                state.reachable(), state.fallback(), state.egress());
    }

    /**
     * A host's state as the health and the endpoints show it.
     *
     * @param state the state
     * @return the view
     */
    static HostStatus view(HostState state) {
        HostState.BlockState block = state.block();
        HostState.Shared shared = state.shared();
        return new HostStatus(state.host(), state.limit(), state.inFlight(), state.waiting(),
                state.spacing().toMillis(), state.pause().toMillis(), block == null ? null
                : new HostStatus.Block(block.why(), block.endsIn().toMillis(), block.count()),
                state.runs(), state.ended(), state.ceiling(), state.stored(), state.share(), state.instances(),
                state.fallback(), state.budgets().stream().map(HostLimits::view).toList(),
                shared == null ? null : new HostStatus.Sharing(shared.egress(), shared.read()));
    }

    private static HostStatus.Budget view(HostState.BudgetState budget) {
        HostState.Allotment allotment = budget.allotment();
        HostState.Kept kept = budget.kept();
        return new HostStatus.Budget(budget.window().toString().substring(2).toLowerCase(Locale.ROOT),
                budget.fixed(), budget.units(), budget.spent(), budget.left(),
                budget.renewsIn() == null ? null : budget.renewsIn().toMillis(), budget.sourceLeft(),
                budget.heldFor() == null ? null : budget.heldFor().toMillis(),
                allotment == null ? null : new HostStatus.Allotment(allotment.granted(), allotment.spent(),
                        allotment.left(), millis(allotment.renewedAgo()), millis(allotment.expiresIn())),
                kept == null ? null : new HostStatus.Store(kept.counted(), kept.ended(), kept.others(),
                        kept.othersGranted(), kept.unallotted()));
    }

    private static Long millis(Duration duration) {
        return duration == null ? null : duration.toMillis();
    }
}
