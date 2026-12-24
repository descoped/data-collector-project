package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The refresh tokens of the runs of a registry, and the locks of their renewals across instances on a shared store of
 * host state: two instances on one store renew one refresh token one at a time.
 */
class RenewalsTest {

    static final String NAME = "vault-rt";

    // one run of a registry holds a refresh token at a time; it may be held again once given back
    @Test
    void oneRunOfARegistryHoldsARefreshToken() {
        Renewals renewals = new Renewals(() -> null, "a");
        Renewals.Held held = renewals.hold(NAME);
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> renewals.hold(NAME));
        assertTrue(refused.getMessage().contains("another running task uses the refresh token"), refused::getMessage);
        renewals.hold("another").close();
        held.close();
        renewals.hold(NAME).close();
    }

    // two instances on one shared store: the second renewal waits until the first gives its lock back, then takes
    // it; the store keeps the lock under a key of its own, which is no host and names nothing of the token
    @Test
    @Timeout(60)
    void twoInstancesRenewOneAtATime() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(10, true);
        Renewals first = new Renewals(() -> store, "instance-a");
        Renewals second = new Renewals(() -> store, "instance-b");
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Renewals.Held lock = first.renewal(NAME);
            String key = Renewals.key(NAME);
            assertTrue(key.startsWith(Renewals.KEY_PREFIX), key);
            assertFalse(key.contains(NAME), key);
            assertEquals(List.of(), store.hosts(), "a lock is no host");
            assertEquals(0, store.count());

            CompletableFuture<Renewals.Held> waiting = CompletableFuture.supplyAsync(() -> {
                try {
                    return second.renewal(NAME);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }, executor);
            assertThrows(TimeoutException.class, () -> waiting.get(500, TimeUnit.MILLISECONDS),
                    "the second waits while the first holds the lock");
            lock.close();
            Renewals.Held taken = waiting.get(20, TimeUnit.SECONDS);
            assertTrue(store.update(key, UnaryOperator.identity()).lease("instance-b").isPresent());
            taken.close();
            assertTrue(store.update(key, UnaryOperator.identity()).leases().isEmpty(), "given back");
        } finally {
            executor.shutdownNow();
        }
    }

    // a renewal that takes longer than its lock's hold keeps the lock: the holder renews its lease, so another instance
    // never takes it, and so never sends the refresh token, while it runs
    @Test
    @Timeout(60)
    void aLongRenewalKeepsItsLock() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(10, true);
        Duration hold = Duration.ofMillis(300);
        Renewals first = new Renewals(() -> store, "instance-a", hold);
        Renewals second = new Renewals(() -> store, "instance-b", hold);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Renewals.Held lock = first.renewal(NAME);
            CompletableFuture<Renewals.Held> waiting = CompletableFuture.supplyAsync(() -> {
                try {
                    return second.renewal(NAME);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }, executor);
            for (int held = 0; held < 6; held++) {
                Thread.sleep(hold.toMillis() / 2);
                lock.requireHeld();
                assertFalse(waiting.isDone(), "the other instance waits while the lock is renewed");
            }
            lock.close();
            waiting.get(20, TimeUnit.SECONDS).close();
        } finally {
            executor.shutdownNow();
        }
    }

    // a lock whose lease another instance took (after it ended, as when the store could not be reached) is lost: the
    // renewal checks it before each attempt, and stops before it sends again
    @Test
    @Timeout(60)
    void aLostLeaseStopsTheRenewalBeforeItsNextAttempt() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(10, true);
        Duration hold = Duration.ofMillis(300);
        String key = Renewals.key(NAME);
        try (Renewals.Held lock = new Renewals(() -> store, "instance-a", hold).renewal(NAME)) {
            lock.requireHeld();
            store.update(key, _ -> new Budget(null, List.of(new Lease("instance-b", 0, 0, 0, null, null, null,
                    Instant.now().plusSeconds(60), List.of()))));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            IllegalStateException lost = null;
            while (lost == null && System.nanoTime() < deadline) {
                try {
                    lock.requireHeld();
                    Thread.sleep(20);
                } catch (IllegalStateException e) {
                    lost = e;
                }
            }
            assertTrue(lost != null && lost.getMessage().contains("lost its lock"), String.valueOf(lost));
            assertTrue(store.update(key, UnaryOperator.identity()).lease("instance-b").isPresent(),
                    "the other instance's lease is left as it is");
        }
        assertTrue(store.update(key, UnaryOperator.identity()).lease("instance-b").isPresent(),
                "giving back a lost lock leaves the other's");
    }

    // a lock past its time no longer counts: an instance that crashed holds it no longer than the hold
    @Test
    void aLockPastItsTimeIsTakenOver() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(10, true);
        String key = Renewals.key(NAME);
        store.update(key, _ -> new Budget(null, List.of(new Lease("crashed", 0, 0, 0, null,
                null, null, Instant.now().minusSeconds(1), List.of()))));
        try (var _ = new Renewals(() -> store, "instance-b").renewal(NAME)) {
            Budget kept = store.update(key, UnaryOperator.identity());
            assertEquals(1, kept.leases().size());
            assertTrue(kept.lease("instance-b").isPresent());
        }
    }

    // a store that cannot be reached fails the renewal: it never goes ahead without its lock, and the message names
    // the refresh token only
    @Test
    void aStoreThatFailsFailsTheRenewal() {
        HostStateStore failing = new FailingStore();
        Renewals renewals = new Renewals(() -> failing, "a");
        IllegalStateException failed = assertThrows(IllegalStateException.class, () -> renewals.renewal(NAME));
        assertTrue(failed.getMessage().contains("cannot acquire its lock"), failed::getMessage);
    }

    // a store that is not shared takes no lock
    @Test
    void aStoreThatIsNotSharedTakesNoLock() throws Exception {
        try (var _ = new Renewals(() -> null, "a").renewal(NAME)) {
            assertTrue(true);
        }
    }

    // a store whose every update fails
    private static final class FailingStore implements HostStateStore {
        @Override
        public String name() {
            return "failing";
        }

        @Override
        public boolean shared() {
            return true;
        }

        @Override
        public Optional<StoredHost> load(String host) {
            return Optional.empty();
        }

        @Override
        public void save(String host, StoredHost state) {
            throw new IllegalStateException("down");
        }

        @Override
        public boolean delete(String host) {
            return false;
        }

        @Override
        public List<String> hosts() {
            return List.of();
        }

        @Override
        public int count() {
            return 0;
        }

        @Override
        public int deleteStale(Instant writtenBefore, Instant now) {
            return 0;
        }

        @Override
        public Budget update(String key, UnaryOperator<Budget> change) {
            throw new IllegalStateException("down");
        }

        @Override
        public Budget read(String key) {
            throw new IllegalStateException("down");
        }

        @Override
        public void close() {
            // nothing to close
        }
    }
}
