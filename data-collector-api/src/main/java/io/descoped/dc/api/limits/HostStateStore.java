package io.descoped.dc.api.limits;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Where dc keeps what it knows of each host between runs and restarts ({@link StoredHost}): the host limiter reads a
 * host's state when it first reaches the host, writes it at once on a block and on its clear, at most once a minute
 * otherwise, and when it drops the host from memory. A store keeps each state in {@link HostStateForm}, so a state a
 * later dc wrote in a form this one does not read is ignored and logged, never a failure.
 * <p>
 * The key is the budget key of the limiter: the host name in lower case, and {@code @} and the egress the instance
 * sends from when it names one ({@code data.collector.limits.egress}); never a URL. Nothing in this interface assumes
 * one instance of dc (no state is "mine"): a store shared by several instances ({@link #shared()}) keeps the same
 * records, and the instances that share a host's budget keep their leases on it with {@link #update}.
 * <p>
 * <b>Leases.</b> Under each key a store keeps a {@link Budget}: the host's state and the {@link Lease}s of the
 * instances. A store only stores: {@link #update} reads what it keeps under a key, applies the change the host
 * limiter gives, and writes the result, in one transaction that no other update of the key interleaves with, also not
 * one of another instance on the same store. How a budget is divided, when a lease expires, the lowest ceiling and
 * blocks across instances are the limiter's (dc's core), the same for every store.
 * <p>
 * <b>Units keys.</b> On a shared store the units spent of a host's budgets ({@code budget n per window}) are kept
 * under a key of their own, {@code units } and the host's name (a space, which no host name and no egress has), never
 * with the egress: a budget of units is the credential's, not the address's. Its state holds only what was spent
 * ({@link StoredHost#spent()}) and a hold ({@link StoredHost#holdUntil()}), and its leases the {@link Allotment}s of
 * the instances. A store keeps, lists, counts, bounds and sweeps it as it does a host's state; the host limiter knows
 * it is no host. Other keys with a space hold leases alone (a lock of a refresh token's renewal): such a key is no
 * host, and the store neither counts, lists nor sweeps it.
 * <p>
 * A store is bounded: it keeps at most so many hosts ({@code data.collector.limits.hosts-kept}, 10 000), and a save
 * of a new host past the bound drops the host written longest ago (a state it cannot read first), never one with a live
 * {@link Lease} (instances share its budget now): the bound waits while every other host is leased. A store is safe
 * for threads; each save, delete and sweep is one transaction where the store has them. A store that fails throws an
 * unchecked exception; the limiter logs it and goes on in memory.
 */
public interface HostStateStore extends AutoCloseable {

    /**
     * The hosts a store keeps when it is not told otherwise.
     */
    int HOSTS_KEPT = 10_000;

    /**
     * The store's name, as the health shows it, such as {@code memory} or {@code local}.
     *
     * @return the name
     */
    String name();

    /**
     * Whether other instances of dc may use the store: then the limiter of each instance shares the budget of every
     * host with the others through leases ({@link #update}). A store that only one instance uses (the server's LMDB,
     * one in memory) is not shared: its instance holds the whole budget of every host, as one server alone does.
     *
     * @return {@code true} when it is shared; {@code false} by default
     */
    default boolean shared() {
        return false;
    }

    /**
     * The state kept of a host.
     *
     * @param host the host, in lower case
     * @return its state, or empty when the store keeps none, or keeps one in a form this dc does not read
     */
    Optional<StoredHost> load(String host);

    /**
     * Keeps the state of a host, in place of what was kept of it; its leases are kept as they are.
     *
     * @param host  the host, in lower case
     * @param state its state
     */
    void save(String host, StoredHost state);

    /**
     * Forgets a host: its state and its leases.
     *
     * @param host the host, in lower case
     * @return whether the store kept anything of it
     */
    boolean delete(String host);

    /**
     * The hosts the store keeps a state of, also those in a form this dc does not read.
     *
     * @return the hosts, sorted
     */
    List<String> hosts();

    /**
     * The hosts the store keeps a state of (on a shared store, the budget keys), also those in a form this dc does
     * not read, counted without reading them.
     *
     * @return the count
     */
    int count();

    /**
     * Forgets every host whose state was written before a time and holds no block, no hold of its budgets (at most a
     * day past when it was written) and no units spent in a window that has not ended ({@link StoredHost#keptUntil()}),
     * in force now, with its leases. A state in a form this dc does not read is kept:
     * a later dc may read it.
     *
     * @param writtenBefore the time
     * @param now           the time now, against which a block is in force or not
     * @return the hosts forgotten
     */
    int deleteStale(Instant writtenBefore, Instant now);

    /**
     * Changes what the store keeps under a key, in one transaction: reads the budget (the state, as {@link #load}
     * reads it, and every lease kept, also one that has expired), applies the change, and keeps what it gives: its
     * state in place of the one kept (a state of {@code null} leaves the one kept as it is), and its leases in place
     * of all the leases kept. No other update of the key, of this store or of another on the same storage, runs
     * between the read and the write. A state kept under a key the store did not keep a state of counts toward its
     * bound as a save does. The change is a pure function of the budget: a store may call it again when it retries the
     * transaction, and only the last call's result is kept. A change that throws changes nothing, and the exception
     * reaches the caller.
     *
     * @param key    the budget key
     * @param change the change
     * @return the budget kept after the change
     */
    Budget update(String key, UnaryOperator<Budget> change);

    /**
     * Reads what the store keeps under a key, as {@link #update} reads it (the state, as {@link #load} reads it, and
     * every lease kept, also one that has expired), and changes nothing: no state, no lease and no record is written,
     * renewed, dropped or counted, and no lock of another update is taken for longer than the read. The one read gives
     * the state and the leases of the key as they were at one moment, so a caller that shows a shared budget (an
     * operator's view of how the instances divide a host's units) reads a host in one call, never one call for each
     * budget or lease.
     * <p>
     * A read that fails is the caller's to show: it must not make a store that refuses calls at once for a while after
     * its storage could not be reached start that period (a failed {@link #update} or {@link #load} does); while the
     * period lasts, a read is refused at once like every call. This is part of the plug-in API (stable, as the rest of
     * this interface): every store gives it, and {@code HostStateStoreContract} holds each to it.
     *
     * @param key the budget key, or a host's units key
     * @return the budget kept, or {@link Budget#EMPTY} when the store keeps nothing under the key (or keeps a state
     * in a form this dc does not read, and no lease)
     */
    Budget read(String key);

    /**
     * Closes the store; what it wrote is kept where the store keeps anything.
     */
    @Override
    void close();
}
