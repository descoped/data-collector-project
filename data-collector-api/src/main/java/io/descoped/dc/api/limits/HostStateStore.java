package io.descoped.dc.api.limits;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Where dc keeps what it knows of each host between runs and restarts ({@link StoredHost}): the host limiter reads a
 * host's state when it first reaches the host, writes it at once on a block and on its clear, at most once a minute
 * otherwise, and when it drops the host from memory. A store keeps each state in {@link HostStateForm}, so a state a
 * later dc wrote in a form this one does not read is ignored and logged, never a failure.
 * <p>
 * The key is the budget key of the limiter, the host name in lower case; nothing in this interface assumes one
 * instance of dc (no state is "mine"): a store shared by several instances keeps the same records, and a later key
 * that adds the egress the instances send from is a longer key of the same kind.
 * <p>
 * A store is bounded: it keeps at most so many hosts ({@code data.collector.limits.hosts-kept}, 10 000), and a save
 * of a new host past the bound drops the host written longest ago (a state it cannot read first). A store is safe for
 * threads; each save, delete and sweep is one transaction where the store has them. A store that fails throws an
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
     * The state kept of a host.
     *
     * @param host the host, in lower case
     * @return its state, or empty when the store keeps none, or keeps one in a form this dc does not read
     */
    Optional<StoredHost> load(String host);

    /**
     * Keeps the state of a host, in place of what was kept of it.
     *
     * @param host  the host, in lower case
     * @param state its state
     */
    void save(String host, StoredHost state);

    /**
     * Forgets a host.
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
     * The hosts the store keeps a state of, also those in a form this dc does not read, counted without reading
     * them.
     *
     * @return the count
     */
    int count();

    /**
     * Forgets every host whose state was written before a time and holds no block in force now. A state in a form
     * this dc does not read is kept: a later dc may read it.
     *
     * @param writtenBefore the time
     * @param now           the time now, against which a block is in force or not
     * @return the hosts forgotten
     */
    int deleteStale(Instant writtenBefore, Instant now);

    /**
     * Closes the store; what it wrote is kept where the store keeps anything.
     */
    @Override
    void close();
}
