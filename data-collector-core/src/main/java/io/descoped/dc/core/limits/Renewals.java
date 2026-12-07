package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * The refresh tokens the runs of one registry of host limiters use, so that a refresh token that rotates is renewed by
 * one run at a time, across the tasks of a server and across instances of dc: an issuer that sees a used refresh token
 * again revokes the grant (RFC 9700 4.14), so dc must never send one that another run already rotated.
 * <ul>
 *     <li><b>In one server.</b> A run holds the names of its refresh tokens for as long as it runs ({@link #hold}); a
 *     run whose refresh token another run of the registry holds is refused before it sends anything. The server's
 *     tasks share one registry, so a task is refused while another of its tasks uses the refresh token.</li>
 *     <li><b>Across instances.</b> When the registry's store of host state is shared, each renewal takes a lock in it
 *     ({@link #renewal}) before it reads the refresh token, and gives it back once the rotated one is written: a record
 *     of its own, under a key of its own, never the budget key of a host. The key is {@value #KEY_PREFIX} and the
 *     SHA-256 of the refresh token's name (base64url), so the store holds neither the name nor anything of the token;
 *     the record is one {@link Lease} of the instance, of no share, which ends after {@link #HOLD} unless it is given
 *     back (an instance that crashed holds it no longer than that). The store keeps a lease only beside a budget key,
 *     and a key with leases alone is no host: the store neither counts, lists nor sweeps it, and it is gone once its
 *     lease is given back. A renewal that waits longer than {@link #WAIT} for another instance's, or cannot reach the
 *     store, fails: a renewal never goes ahead without its lock.</li>
 *     <li>A store that is not shared is this instance's alone: the hold of the run is the lock.</li>
 * </ul>
 */
public final class Renewals {

    /**
     * How long a lock of a renewal holds at most, unless it is given back: longer than a renewal's three attempts at
     * the token endpoint with their waits.
     */
    public static final Duration HOLD = Duration.ofMinutes(2);

    /**
     * How long a renewal waits at most for the lock another instance holds.
     */
    public static final Duration WAIT = Duration.ofMinutes(3);

    /**
     * The beginning of the key of a lock in the store of host state: a space, which no host name and no egress has.
     */
    static final String KEY_PREFIX = "refresh-token ";

    private static final Logger LOG = LoggerFactory.getLogger(Renewals.class);
    private static final long PAUSE_MILLIS = 100;

    private final Supplier<HostStateStore> store;
    private final String instance;
    private final Set<String> held = ConcurrentHashMap.newKeySet();

    /**
     * The renewals of a registry.
     *
     * @param store    the store a lock is taken in, or {@code null} when the registry's store is not shared
     * @param instance the id of the registry as an instance of dc
     */
    Renewals(Supplier<HostStateStore> store, String instance) {
        this.store = store;
        this.instance = instance;
    }

    /**
     * Something held until it is closed.
     */
    public interface Held extends AutoCloseable {
        /**
         * Gives it back.
         */
        @Override
        void close();
    }

    /**
     * Holds a refresh token for a run of the registry, until the run ends.
     *
     * @param name the name of the refresh token's secret
     * @return the hold, closed when the run ends
     * @throws IllegalStateException when another run of the registry holds it
     */
    public Held hold(String name) {
        if (!held.add(name)) {
            throw new IllegalStateException("another running task uses the refresh token '" + name + "'");
        }
        return () -> held.remove(name);
    }

    /**
     * Takes the lock of a renewal of a refresh token across instances, waiting for another instance's to be given
     * back; on a store that is not shared, at once.
     *
     * @param name the name of the refresh token's secret
     * @return the lock, closed once the rotated refresh token is written
     * @throws InterruptedException  when the thread is interrupted while it waits
     * @throws IllegalStateException when another instance held it for longer than {@link #WAIT}, or the store cannot
     *                               be reached; the message names the refresh token, never its value
     */
    public Held renewal(String name) throws InterruptedException {
        HostStateStore on = store.get();
        if (on == null) {
            return () -> {
                // nothing to give back: the hold of the run is the lock
            };
        }
        String key = key(name);
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (true) {
            Instant now = Instant.now();
            Budget kept;
            try {
                kept = on.update(key, budget -> take(budget, now));
            } catch (RuntimeException e) {
                throw new IllegalStateException("The renewal of the refresh token '" + name + "' cannot take its lock"
                        + " in the store of host state " + on.name() + ": " + e.getClass().getSimpleName());
            }
            if (kept.lease(instance).filter(lease -> lease.liveAt(now)).isPresent()) {
                return () -> release(on, key, name);
            }
            if (System.nanoTime() - deadline > 0) {
                throw new IllegalStateException("The renewal of the refresh token '" + name + "' waited "
                        + WAIT.toMinutes() + " minutes for another instance of dc that renews it");
            }
            Thread.sleep(PAUSE_MILLIS + ThreadLocalRandom.current().nextLong(PAUSE_MILLIS));
        }
    }

    // the lock taken when no other instance holds one that still counts; the leases past their time are dropped
    private Budget take(Budget budget, Instant now) {
        List<Lease> live = new ArrayList<>();
        for (Lease lease : budget.leases()) {
            if (lease.liveAt(now) && !lease.instance().equals(instance)) {
                live.add(lease);
            }
        }
        if (!live.isEmpty()) {
            return new Budget(null, live);
        }
        return new Budget(null, List.of(new Lease(instance, 0, 0, 0, null, null, null, now.plus(HOLD))));
    }

    // the lock given back; one that cannot be given back ends after its hold
    private void release(HostStateStore on, String key, String name) {
        try {
            on.update(key, budget -> new Budget(null, budget.leases().stream()
                    .filter(lease -> !lease.instance().equals(instance)).toList()));
        } catch (RuntimeException e) {
            LOG.warn("The lock of the renewal of the refresh token '{}' was not given back: it ends after {} ({})",
                    name, HOLD, e.getClass().getSimpleName());
        }
    }

    /**
     * The key of the lock of a refresh token in the store of host state.
     *
     * @param name the name of the refresh token's secret
     * @return the key
     */
    static String key(String name) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
