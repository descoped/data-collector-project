package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateForm;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.Spent;
import io.descoped.dc.api.limits.StoredHost;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What every host state store does, as tests: a store's test class extends it, says how its store is made and how
 * a form is put in it as it is, and passes. A caller of {@link HostStateStore} can then not tell the stores apart,
 * except in whether what a store keeps {@link #keepsAfterClose() outlives it}.
 * <p>
 * <b>Leases.</b> A store only stores: the leases of the instances that share a host's budget are kept as they are
 * given, also past their expiry, and what they mean (shares, rebalancing by use, expiry, the lowest ceiling, blocks
 * across instances) is the host limiter's, tested in dc's core. What the limiter needs of a store is held here: a
 * first update grants (it sees nothing kept), a renewal replaces one instance's lease and keeps the others' with what
 * each used and wants, a lease past its expiry is still given back until the limiter drops it, the state an update
 * gives (its ceiling, its block) is kept as given, and updates of one key from many threads, and from a second store
 * on the same storage where there is one ({@link #sameStorage}), never lose one another.
 * <p>
 * <b>Units.</b> The units spent of a host's budgets, shared by the instances, are kept under the host's units key
 * ({@code units <host>}): its state holds what was spent and a hold, and its leases the instances' allotments. A store
 * keeps both as given, keeps the key as it keeps a host (listed, counted, swept by its time written, kept while its hold
 * is in force), and concurrent renewals that each add what they spent lose no unit.
 * <p>
 * Every test makes its own store with {@link #store(int)} and closes it.
 */
public abstract class HostStateStoreContract {

    private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");

    /**
     * Creates the contract's tests.
     */
    protected HostStateStoreContract() {
        // the subclass says how the store is made
    }

    /**
     * Makes a store.
     *
     * @param hostsKept the most hosts it keeps
     * @return a new store, empty at the first call of a test; a second call in one test gives a store on what the first
     * wrote, where the store keeps anything after it is closed
     */
    protected abstract HostStateStore store(int hostsKept);

    /**
     * Puts a form in a store as it is given, as a later dc might have written it, the bound holding.
     *
     * @param store the store
     * @param host  the host
     * @param form  the form
     */
    protected abstract void writeForm(HostStateStore store, String host, byte[] form);

    /**
     * Whether what a store keeps outlives it: a store made after it is closed reads it.
     *
     * @return {@code true} when it does
     */
    protected abstract boolean keepsAfterClose();

    /**
     * A second store on the storage of a store, as another instance of dc opens it, when the store is shared.
     *
     * @param store the store
     * @return a new store on the same storage, which the test closes, or {@code null} when another instance cannot
     * open one (a store of one process)
     */
    protected HostStateStore sameStorage(HostStateStore store) {
        return null;
    }

    private static Lease lease(String instance, int share, int parts, int used, Integer wants, Instant expires) {
        return new Lease(instance, share, parts, used, wants, wants == null ? null : 4, Duration.ofMillis(250), expires,
                List.of());
    }

    // a budget with its leases by instance: a store keeps them in an order of its own
    private static Budget sorted(Budget budget) {
        return new Budget(budget.state(), budget.leases().stream().sorted(Comparator.comparing(Lease::instance))
                .toList());
    }

    // a change that keeps the state and puts one lease in place of the instance's
    private static UnaryOperator<Budget> renew(Lease lease) {
        return budget -> {
            List<Lease> leases = new ArrayList<>(budget.leases().stream()
                    .filter(other -> !other.instance().equals(lease.instance())).toList());
            leases.add(lease);
            return new Budget(budget.state(), leases);
        };
    }

    private static StoredHost state(int limit, Instant written) {
        return new StoredHost(limit, null, null, null, null, 0, null, written, List.of(), null);
    }

    private static StoredHost spent(Instant written) {
        return new StoredHost(2, null, null, null, null, 0, null, written, List.of(
                new Spent(Duration.ofHours(1), false, written.minus(Duration.ofMinutes(30)), Duration.ofMinutes(1),
                        List.of(12L, 0L, 40L), 310L, written, written.plus(Duration.ofMinutes(30))),
                new Spent(Duration.ofHours(1), true, written.minus(Duration.ofHours(3)), Duration.ofHours(1),
                        List.of(900L), null, null, null)), written.plus(Duration.ofHours(1)));
    }

    private static StoredHost full(Instant written) {
        return new StoredHost(4, 4, 2, Duration.ofMillis(12),
                new StoredHost.Block(written.plus(Duration.ofMinutes(15)), "BLOCKED", "a cf-mitigated header", 2),
                2, written, written, List.of(), null);
    }

    @Test
    void thatAStateIsKeptReplacedAndForgotten() {
        try (HostStateStore store = store(10)) {
            assertFalse(store.name().isBlank());
            assertEquals(Optional.empty(), store.load("a.test"));
            assertEquals(List.of(), store.hosts());
            assertEquals(0, store.count());
            store.save("b.test", full(T0));
            store.save("a.test", state(3, T0));
            assertEquals(Optional.of(full(T0)), store.load("b.test"), "every part, a block too");
            assertEquals(List.of("a.test", "b.test"), store.hosts(), "sorted");
            assertEquals(2, store.count());
            store.save("a.test", state(5, T0.plusSeconds(1)));
            assertEquals(5, store.load("a.test").orElseThrow().limit(), "a save replaces");
            assertEquals(2, store.count(), "a host saved again is counted once");
            assertTrue(store.delete("a.test"));
            assertFalse(store.delete("a.test"));
            assertEquals(Optional.empty(), store.load("a.test"));
            assertEquals(List.of("b.test"), store.hosts());
            assertEquals(1, store.count());
        }
    }

    // the units spent of two budgets, one with the source's word, and a hold: kept as they were saved, and a hold
    // in force keeps a stale host
    @Test
    void thatWhatWasSpentOfABudgetAndAHoldAreKept() {
        try (HostStateStore store = store(10)) {
            StoredHost spent = spent(T0);
            store.save("quota.test", spent);
            assertEquals(Optional.of(spent), store.load("quota.test"), "every bucket, the word and the hold");
            store.save("old.test", state(1, T0));
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofMinutes(5))));
            assertEquals(List.of("quota.test"), store.hosts(), "an active hold is kept");
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofHours(2))));
            assertEquals(List.of(), store.hosts(), "and forgotten once it ended");
        }
    }

    // the units spent in a window that has not ended keep a state that is old: a store forgets it once the window has
    // ended, never before, with no block and no hold
    @Test
    void thatSpentUnitsKeepAStateUntilTheirWindowEnds() {
        try (HostStateStore store = store(10)) {
            StoredHost daily = new StoredHost(2, null, null, null, null, 0, null, T0, List.of(
                    new Spent(Duration.ofDays(1), true, T0, Duration.ofDays(1), List.of(90_000L), null, null, null)),
                    null);
            store.save("daily.test", daily);
            store.save("none.test", new StoredHost(2, null, null, null, null, 0, null, T0, List.of(
                    new Spent(Duration.ofDays(1), true, T0, Duration.ofDays(1), List.of(0L), null, null, null)),
                    null));
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofHours(3))),
                    "the state with nothing spent goes, the one with units that count stays");
            assertEquals(List.of("daily.test"), store.hosts());
            assertEquals(0, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofHours(23))));
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofHours(25))), "and goes when the"
                    + " window has ended");
            assertEquals(List.of(), store.hosts());
        }
    }

    @Test
    void thatAStateWithNothingLearnedIsKeptAsItIs() {
        try (HostStateStore store = store(10)) {
            StoredHost bare = state(1, T0);
            store.save("bare.test", bare);
            StoredHost read = store.load("bare.test").orElseThrow();
            assertEquals(bare, read);
            assertNull(read.ssthresh());
            assertNull(read.ceiling());
            assertNull(read.baseline());
            assertNull(read.block());
            assertNull(read.lastBlock());
            assertEquals(0, read.blocks());
        }
    }

    // a form of a version this dc does not read, or one it cannot parse, is ignored: never a failure
    @Test
    void thatAFormOfAnotherVersionIsIgnored() {
        try (HostStateStore store = store(10)) {
            writeForm(store, "later.test", ("{\"version\":2,\"limit\":4,\"writtenMillis\":"
                    + T0.toEpochMilli() + "}").getBytes(StandardCharsets.UTF_8));
            writeForm(store, "broken.test", "not json".getBytes(StandardCharsets.UTF_8));
            writeForm(store, "wrong.test", "{\"version\":1,\"limit\":0}".getBytes(StandardCharsets.UTF_8));
            assertEquals(Optional.empty(), store.load("later.test"));
            assertEquals(Optional.empty(), store.load("broken.test"));
            assertEquals(Optional.empty(), store.load("wrong.test"));
            assertEquals(List.of("broken.test", "later.test", "wrong.test"), store.hosts(), "kept, not read");
            assertEquals(3, store.count(), "counted, not read");
            assertEquals(0, store.deleteStale(T0.plus(Duration.ofDays(365)), T0), "a later dc may read them");
            store.save("later.test", state(2, T0));
            assertEquals(2, store.load("later.test").orElseThrow().limit(), "this dc's save replaces it");
            assertTrue(store.delete("broken.test"));
        }
    }

    // a form of version 1 without the count of blocks reads none
    @Test
    void thatAFormWithoutTheCountOfBlocksReadsNone() {
        try (HostStateStore store = store(10)) {
            writeForm(store, "early.test", ("{\"version\":1,\"limit\":3,\"lastBlockMillis\":" + T0.toEpochMilli()
                    + ",\"writtenMillis\":" + T0.toEpochMilli() + "}").getBytes(StandardCharsets.UTF_8));
            StoredHost read = store.load("early.test").orElseThrow();
            assertEquals(0, read.blocks());
            assertEquals(T0, read.lastBlock());
        }
    }

    @Test
    void thatTheFormNamesItsVersion() {
        String form = new String(HostStateForm.write(full(T0)), StandardCharsets.UTF_8);
        assertTrue(form.startsWith("{\"version\":" + HostStateForm.VERSION + ","), form);
        assertFalse(form.contains("http"), "no URL");
    }

    // the host written longest ago goes first, one whose form this dc does not read before it
    @Test
    void thatTheBoundDropsTheHostWrittenLongestAgo() {
        try (HostStateStore store = store(3)) {
            store.save("b.test", state(1, T0.plusSeconds(2)));
            store.save("a.test", state(1, T0.plusSeconds(1)));
            store.save("c.test", state(1, T0.plusSeconds(3)));
            store.save("a.test", state(2, T0.plusSeconds(1)));
            assertEquals(List.of("a.test", "b.test", "c.test"), store.hosts(), "a host kept again is no new host");
            store.save("d.test", state(1, T0.plusSeconds(4)));
            assertEquals(List.of("b.test", "c.test", "d.test"), store.hosts(), "a.test was written longest ago");
            writeForm(store, "later.test", "{\"version\":9}".getBytes(StandardCharsets.UTF_8));
            assertEquals(List.of("c.test", "d.test", "later.test"), store.hosts());
            store.save("e.test", state(1, T0.plusSeconds(5)));
            assertEquals(List.of("c.test", "d.test", "e.test"), store.hosts(), "the form that cannot be read is "
                    + "removed first");
            assertEquals(3, store.count(), "the bound");
        }
    }

    @Test
    void thatAStaleHostIsForgottenUnlessItsBlockHolds() {
        try (HostStateStore store = store(10)) {
            store.save("old.test", state(1, T0));
            store.save("blocked.test", full(T0));
            store.save("new.test", state(1, T0.plus(Duration.ofDays(20))));
            Instant now = T0.plus(Duration.ofMinutes(5));
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), now));
            assertEquals(List.of("blocked.test", "new.test"), store.hosts(), "an active block is kept");
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofHours(1))));
            assertEquals(List.of("new.test"), store.hosts(), "and forgotten once it ended");
        }
    }

    @Test
    void thatSavesFromManyThreadsAreAllKept() throws InterruptedException {
        try (HostStateStore store = store(1_000)) {
            List<Thread> threads = new ArrayList<>();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            for (int t = 0; t < 8; t++) {
                int thread = t;
                threads.add(Thread.ofVirtual().start(() -> {
                    try {
                        for (int i = 0; i < 25; i++) {
                            store.save("h" + thread + "-" + i + ".test", state(1 + i, T0.plusMillis(i)));
                            store.load("h" + thread + "-" + i + ".test").orElseThrow();
                        }
                    } catch (Throwable e) {
                        failure.set(e);
                    }
                }));
            }
            for (Thread thread : threads) {
                thread.join();
            }
            assertNull(failure.get());
            assertEquals(200, store.hosts().size());
            assertEquals(200, store.count());
        }
    }

    // grant: a first update sees nothing kept; renew: a lease in place of the instance's, the others' kept as written
    @Test
    void thatAnUpdateGrantsAndRenewsALeaseKeepingTheOthers() {
        try (HostStateStore store = store(10)) {
            Instant expires = T0.plusSeconds(30);
            AtomicReference<Budget> seen = new AtomicReference<>();
            Budget first = store.update("a.test", budget -> {
                seen.set(budget);
                return renew(lease("one", 2, 4, 0, null, expires)).apply(budget);
            });
            assertEquals(Budget.EMPTY, seen.get(), "nothing kept");
            assertEquals(List.of(lease("one", 2, 4, 0, null, expires)), first.leases());
            assertNull(first.state(), "no state given, none kept");
            assertEquals(List.of(), store.hosts(), "a key with only leases is not a stored host");

            store.update("a.test", renew(lease("two", 2, 4, 1, 1, expires)));
            Budget renewed = store.update("a.test", budget -> {
                seen.set(budget);
                return renew(lease("one", 3, 4, 4, null, expires.plusSeconds(10))).apply(budget);
            });
            assertEquals(2, seen.get().leases().size(), "the renewal sees every lease");
            assertEquals(lease("two", 2, 4, 1, 1, expires), renewed.lease("two").orElseThrow(),
                    "the other's lease as it wrote it, with what it used and wants");
            assertEquals(lease("one", 3, 4, 4, null, expires.plusSeconds(10)), renewed.lease("one").orElseThrow());
            assertEquals(sorted(renewed), sorted(store.update("a.test", UnaryOperator.identity())), "kept");
            assertEquals(Budget.EMPTY, store.update("b.test", UnaryOperator.identity()), "only one key's leases");

            store.update("a.test", budget -> new Budget(budget.state(), budget.leases().stream()
                    .filter(lease -> !lease.instance().equals("one")).toList()));
            assertEquals(List.of("two"), store.update("a.test", UnaryOperator.identity()).leases().stream()
                    .map(Lease::instance).toList(), "a lease given back is gone");
        }
    }

    // the lock of a refresh token's renewal: a key of its own, with a space, which no host has, and one lease of no
    // share; taken, it is no host (neither listed, counted nor swept), and given back it is gone
    @Test
    void thatALockOfLeasesAloneIsNoHostAndIsGoneWhenGivenBack() {
        try (HostStateStore store = store(10)) {
            String key = "refresh-token DrF2Q9TpJhFjeDpCCFnJLH0hL6liQQahK1EK--wmYSA";
            Lease lock = new Lease("one", 0, 0, 0, null, null, null, T0.plusSeconds(120), List.of());
            store.save("a.test", state(1, T0));
            Budget taken = store.update(key, budget -> budget.leases().isEmpty()
                    ? new Budget(null, List.of(lock)) : budget);
            assertEquals(List.of(lock), taken.leases());
            assertNull(taken.state());
            assertEquals(List.of(lock), store.update(key, UnaryOperator.identity()).leases(), "kept");
            assertEquals(List.of("a.test"), store.hosts(), "a lock is no host");
            assertEquals(1, store.count());
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0), "the host only");
            assertEquals(List.of(lock), store.update(key, UnaryOperator.identity()).leases(), "a lock is not swept");
            Lease other = new Lease("two", 0, 0, 0, null, null, null, T0.plusSeconds(120), List.of());
            assertEquals(List.of(lock), store.update(key, budget -> budget.leases().isEmpty()
                    ? new Budget(null, List.of(other)) : budget).leases(), "held: another cannot take it");

            store.update(key, budget -> new Budget(null, List.of()));
            assertEquals(Budget.EMPTY, store.update(key, UnaryOperator.identity()), "given back, gone");
            assertEquals(List.of(), store.hosts());
            assertEquals(0, store.count());
        }
    }

    // expiry is the limiter's: a store gives back a lease past its time, every field as it was written
    @Test
    void thatALeasePastItsExpiryIsGivenBackAsItWasWritten() {
        try (HostStateStore store = store(10)) {
            Lease whole = new Lease("whole", 0, 0, 7, 3, null, null, T0.minusSeconds(1), List.of());
            Lease held = new Lease("held", 0, 1000, 0, null, 2, Duration.ofSeconds(2), T0.plusMillis(1),
                    List.of());
            store.update("a.test", renew(whole));
            Budget kept = store.update("a.test", renew(held));
            assertEquals(List.of(whole, held), kept.leases().stream()
                    .sorted(Comparator.comparing(Lease::instance).reversed()).toList());
            assertFalse(kept.lease("whole").orElseThrow().liveAt(T0), "past its time, still kept");
        }
    }

    // the lowest ceiling and blocks across instances are the limiter's: the state an update gives is kept as given,
    // a save keeps the leases, and a state of null leaves the one kept
    @Test
    void thatTheStateAnUpdateGivesIsKeptAsGiven() {
        try (HostStateStore store = store(10)) {
            store.update("a.test", budget -> new Budget(full(T0), List.of(lease("one", 1, 2, 1, null, T0))));
            assertEquals(Optional.of(full(T0)), store.load("a.test"), "its ceiling and its block");
            assertEquals(List.of("a.test"), store.hosts());
            Budget kept = store.update("a.test", budget -> new Budget(null, budget.leases()));
            assertEquals(full(T0), kept.state(), "a state of null leaves the one kept");
            store.save("a.test", state(3, T0.plusSeconds(1)));
            kept = store.update("a.test", UnaryOperator.identity());
            assertEquals(state(3, T0.plusSeconds(1)), kept.state());
            assertEquals(List.of(lease("one", 1, 2, 1, null, T0)), kept.leases(), "a save keeps the leases");
            StoredHost lower = new StoredHost(1, 1, 1, null, null, 1, T0, T0.plusSeconds(2), List.of(), null);
            assertEquals(lower, store.update("a.test", budget -> new Budget(lower, budget.leases())).state());
            assertTrue(store.delete("a.test"));
            assertEquals(Budget.EMPTY, store.update("a.test", UnaryOperator.identity()), "the leases are forgotten too");
            store.update("b.test", budget -> new Budget(null, List.of(lease("one", 1, 2, 1, null, T0))));
            assertTrue(store.delete("b.test"), "a key with only leases is kept, and forgotten");
        }
    }

    @Test
    void thatAStaleHostIsForgottenWithItsLeases() {
        try (HostStateStore store = store(10)) {
            store.update("old.test", budget -> new Budget(state(1, T0), List.of(lease("one", 1, 2, 1, null, T0))));
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0));
            assertEquals(Budget.EMPTY, store.update("old.test", UnaryOperator.identity()));
        }
    }

    // the bound never drops a host whose budget instances share now (a live lease): its count and allotments would be
    // lost while they are used; it drops it once the lease ended
    @Test
    void thatTheBoundKeepsAHostWithALiveLease() {
        try (HostStateStore store = store(2)) {
            Instant live = Instant.now().plus(Duration.ofMinutes(5));
            store.update("units leased.test", budget -> new Budget(state(1, T0), List.of(lease("one", 0, 0, 0, null,
                    live))));
            store.save("b.test", state(1, T0.plusSeconds(1)));
            store.save("c.test", state(1, T0.plusSeconds(2)));
            assertEquals(List.of("c.test", "units leased.test"), store.hosts(), "the leased one is kept");
            store.update("units leased.test", budget -> new Budget(budget.state(), List.of(lease("one", 0, 0, 0, null,
                    Instant.now().minusSeconds(1)))));
            store.save("d.test", state(1, T0.plusSeconds(3)));
            assertEquals(List.of("c.test", "d.test"), store.hosts(), "its lease ended");
        }
    }

    // a state an update keeps under a new key counts toward the bound as a save does
    @Test
    void thatAnUpdateKeepsTheBound() {
        try (HostStateStore store = store(2)) {
            store.save("a.test", state(1, T0));
            store.save("b.test", state(1, T0.plusSeconds(1)));
            store.update("c.test", budget -> new Budget(state(1, T0.plusSeconds(2)), budget.leases()));
            assertEquals(List.of("b.test", "c.test"), store.hosts());
        }
    }

    // a change that throws changes nothing, and its exception reaches the caller
    @Test
    void thatAChangeThatThrowsChangesNothing() {
        try (HostStateStore store = store(10)) {
            store.update("a.test", budget -> new Budget(state(2, T0), List.of(lease("one", 1, 2, 1, null, T0))));
            IllegalStateException thrown = new IllegalStateException("the change failed");
            assertSame(thrown, assertThrows(IllegalStateException.class, () -> store.update("a.test", budget -> {
                throw thrown;
            })));
            Budget kept = store.update("a.test", UnaryOperator.identity());
            assertEquals(state(2, T0), kept.state());
            assertEquals(1, kept.leases().size());
        }
    }

    // concurrent renewals: each of many threads renews its own lease, counting in it and in the state, from this
    // store and, where there is one, from a second store on the same storage: no update is lost
    @Test
    void thatConcurrentRenewalsLoseNothing() throws InterruptedException {
        try (HostStateStore store = store(10)) {
            HostStateStore second = sameStorage(store);
            try {
                int threadCount = 8;
                int renewals = 25;
                List<Thread> threads = new ArrayList<>();
                AtomicReference<Throwable> failure = new AtomicReference<>();
                for (int t = 0; t < threadCount; t++) {
                    String instance = "instance-" + t;
                    HostStateStore mine = second != null && t % 2 == 1 ? second : store;
                    threads.add(Thread.ofVirtual().start(() -> {
                        try {
                            for (int i = 0; i < renewals; i++) {
                                mine.update("shared.test", budget -> {
                                    int used = budget.lease(instance).map(Lease::used).orElse(0);
                                    int limit = budget.state() == null ? 0 : budget.state().limit();
                                    List<Lease> leases = new ArrayList<>(budget.leases().stream()
                                            .filter(other -> !other.instance().equals(instance)).toList());
                                    leases.add(lease(instance, 0, 0, used + 1, 1, T0));
                                    return new Budget(state(limit + 1, T0), leases);
                                });
                            }
                        } catch (Throwable e) {
                            failure.set(e);
                        }
                    }));
                }
                for (Thread thread : threads) {
                    thread.join();
                }
                assertNull(failure.get());
                Budget kept = store.update("shared.test", UnaryOperator.identity());
                assertEquals(threadCount * renewals, kept.state().limit(), "no update of the state is lost");
                assertEquals(threadCount, kept.leases().size());
                kept.leases().forEach(lease -> assertEquals(renewals, lease.used(), lease.instance()));
            } finally {
                if (second != null) {
                    second.close();
                }
            }
        }
    }

    private static Lease allotted(String instance, long granted, long spent, Long wants, Instant expires) {
        return new Lease(instance, 0, 0, 0, null, null, null, expires, List.of(
                new Allotment(Duration.ofHours(1), true, 600, granted, spent, wants, null, 0),
                new Allotment(Duration.ofMinutes(1), false, 10, granted / 60, spent / 60, null,
                        Instant.ofEpochMilli(1_700_000_000_123L), 7)));
    }

    // the units key of a host: what was spent, a hold, and an allotment on each lease, kept as given
    @Test
    void thatTheUnitsOfAHostAndTheAllotmentsOfItsLeasesAreKeptAsGiven() {
        try (HostStateStore store = store(10)) {
            String key = "units quota.test";
            Lease one = allotted("one", 360, 212, null, T0.plusSeconds(30));
            Lease two = allotted("two", 120, 0, 40L, T0.plusSeconds(20));
            Budget kept = store.update(key, budget -> new Budget(spent(T0), List.of(one, two)));
            assertEquals(new Budget(spent(T0), List.of(one, two)), sorted(kept));
            assertEquals(new Budget(spent(T0), List.of(one, two)), sorted(store.update(key, UnaryOperator.identity())),
                    "every bucket, the hold, and each allotment");
            Lease renewed = allotted("one", 300, 360, 200L, T0.plusSeconds(40));
            assertEquals(List.of(renewed, two), sorted(store.update(key, renew(renewed))).leases(),
                    "a renewal replaces one instance's allotments, the other's as it wrote them");
            assertEquals(Optional.of(spent(T0)), store.load(key));
        }
    }

    // a read gives what is kept under a key as one update reads it, leases past their expiry too, and changes nothing:
    // a key kept nothing under stays nothing (no row, not listed, not counted), and what is kept is as it was
    @Test
    void thatAReadGivesWhatIsKeptAndChangesNothing() {
        try (HostStateStore store = store(10)) {
            assertEquals(Budget.EMPTY, store.read("units quota.test"), "nothing kept");
            assertEquals(List.of(), store.hosts(), "a read of nothing keeps nothing");
            assertEquals(0, store.count());

            Lease one = allotted("one", 360, 212, null, T0.plusSeconds(30));
            Lease ended = allotted("two", 120, 0, 40L, T0.minusSeconds(20));
            store.update("units quota.test", budget -> new Budget(spent(T0), List.of(one, ended)));
            store.update("only.test", renew(lease("one", 1, 2, 1, null, T0.plusSeconds(30))));
            store.save("quota.test", state(2, T0));

            Budget read = store.read("units quota.test");
            assertEquals(new Budget(spent(T0), List.of(one, ended)), sorted(read),
                    "the state and every lease, the one past its expiry too, every bucket and allotment as kept");
            assertEquals(new Budget(null, List.of(lease("one", 1, 2, 1, null, T0.plusSeconds(30)))),
                    store.read("only.test"), "the leases of a key without a state");
            assertEquals(new Budget(state(2, T0), List.of()), store.read("quota.test"));

            assertEquals(List.of("quota.test", "units quota.test"), store.hosts());
            assertEquals(2, store.count());
            for (int i = 0; i < 3; i++) {
                store.read("units quota.test");
                store.read("only.test");
                store.read("nothing.test");
            }
            assertEquals(read, store.read("units quota.test"), "reading again changes nothing");
            assertEquals(Optional.of(spent(T0)), store.load("units quota.test"), "the state is as it was written");
            assertEquals(List.of("quota.test", "units quota.test"), store.hosts());
            assertEquals(Budget.EMPTY, store.read("nothing.test"));
            assertEquals(2, store.count(), "a read keeps and drops nothing");
        }
    }

    // a units key is kept as a host is: listed, counted, swept by its time written once its hold has ended
    @Test
    void thatAUnitsKeyIsKeptAsAHostIs() {
        try (HostStateStore store = store(10)) {
            store.update("units quota.test", budget -> new Budget(spent(T0), List.of(allotted("one", 10, 0, null,
                    T0.plusSeconds(30)))));
            store.save("quota.test", state(2, T0));
            assertEquals(List.of("quota.test", "units quota.test"), store.hosts());
            assertEquals(2, store.count());
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofMinutes(5))), "its hold keeps it");
            assertEquals(List.of("units quota.test"), store.hosts());
            assertEquals(1, store.deleteStale(T0.plusSeconds(1), T0.plus(Duration.ofHours(2))));
            assertEquals(Budget.EMPTY, store.update("units quota.test", UnaryOperator.identity()),
                    "swept with its allotments");
        }
    }

    // concurrent renewals of a units key: each adds what it spent to the count and keeps its allotment, from this store
    // and, where there is one, from a second store on the same storage: no unit is lost
    @Test
    void thatConcurrentRenewalsLoseNoUnitSpent() throws InterruptedException {
        try (HostStateStore store = store(10)) {
            HostStateStore second = sameStorage(store);
            try {
                int threadCount = 6;
                int renewals = 20;
                List<Thread> threads = new ArrayList<>();
                AtomicReference<Throwable> failure = new AtomicReference<>();
                for (int t = 0; t < threadCount; t++) {
                    String instance = "instance-" + t;
                    long spentEach = t + 1L;
                    HostStateStore mine = second != null && t % 2 == 1 ? second : store;
                    threads.add(Thread.ofVirtual().start(() -> {
                        try {
                            for (int i = 0; i < renewals; i++) {
                                mine.update("units shared.test", budget -> {
                                    long counted = budget.state() == null ? 0
                                            : budget.state().spent().getFirst().units().getFirst();
                                    long reported = budget.lease(instance).map(lease -> lease.allotments()
                                            .getFirst().spent()).orElse(0L);
                                    List<Lease> leases = new ArrayList<>(budget.leases().stream()
                                            .filter(other -> !other.instance().equals(instance)).toList());
                                    leases.add(new Lease(instance, 0, 0, 0, null, null, null, T0, List.of(
                                            new Allotment(Duration.ofHours(1), true, 100, 10, reported + spentEach,
                                                    null, null, 0))));
                                    return new Budget(new StoredHost(1, null, null, null, null, 0, null, T0,
                                            List.of(new Spent(Duration.ofHours(1), true, T0, Duration.ofHours(1),
                                                    List.of(counted + spentEach), null, null, null)), null), leases);
                                });
                            }
                        } catch (Throwable e) {
                            failure.set(e);
                        }
                    }));
                }
                for (Thread thread : threads) {
                    thread.join();
                }
                assertNull(failure.get());
                Budget kept = store.update("units shared.test", UnaryOperator.identity());
                long each = (long) threadCount * (threadCount + 1) / 2;
                assertEquals(each * renewals, kept.state().spent().getFirst().units().getFirst(),
                        "no unit spent is lost");
                assertEquals(threadCount, kept.leases().size());
                for (int t = 0; t < threadCount; t++) {
                    assertEquals((t + 1L) * renewals, kept.lease("instance-" + t).orElseThrow().allotments()
                            .getFirst().spent());
                }
            } finally {
                if (second != null) {
                    second.close();
                }
            }
        }
    }

    @Test
    void thatWhatIsKeptOutlivesTheStoreWhereItKeepsAnything() {
        HostStateStore first = store(10);
        first.save("kept.test", full(T0));
        first.close();
        try (HostStateStore second = store(10)) {
            assertEquals(keepsAfterClose() ? Optional.of(full(T0)) : Optional.empty(), second.load("kept.test"));
        }
    }

    @Test
    void thatTheLeasesOfABudgetOutliveTheStoreWhereItKeepsAnything() {
        Lease lease = lease("one", 1, 2, 1, null, T0);
        HostStateStore first = store(10);
        first.update("kept.test", renew(lease));
        first.close();
        try (HostStateStore second = store(10)) {
            assertEquals(keepsAfterClose() ? List.of(lease) : List.of(),
                    second.update("kept.test", UnaryOperator.identity()).leases());
        }
    }
}
