package io.descoped.dc.test.limits;

import io.descoped.dc.api.limits.HostStateForm;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What every store of host state does, as tests: a store's test class extends it, says how its store is made and how
 * a form is put in it as it is, and passes. A caller of {@link HostStateStore} can then not tell the stores apart,
 * except in whether what a store keeps {@link #keepsAfterClose() outlives it}.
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

    private static StoredHost state(int limit, Instant written) {
        return new StoredHost(limit, null, null, null, null, 0, null, written);
    }

    private static StoredHost full(Instant written) {
        return new StoredHost(4, 4, 2, Duration.ofMillis(12),
                new StoredHost.Block(written.plus(Duration.ofMinutes(15)), "BLOCKED", "a cf-mitigated header", 2),
                2, written, written);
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
            assertEquals(List.of("c.test", "d.test", "e.test"), store.hosts(), "the form not read goes first");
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
            assertEquals(List.of("blocked.test", "new.test"), store.hosts(), "a block in force is kept");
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

    @Test
    void thatWhatIsKeptOutlivesTheStoreWhereItKeepsAnything() {
        HostStateStore first = store(10);
        first.save("kept.test", full(T0));
        first.close();
        try (HostStateStore second = store(10)) {
            assertEquals(keepsAfterClose() ? Optional.of(full(T0)) : Optional.empty(), second.load("kept.test"));
        }
    }
}
