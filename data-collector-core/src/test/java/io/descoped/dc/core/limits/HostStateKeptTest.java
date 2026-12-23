package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static io.descoped.dc.core.limits.GateTest.HOST;
import static io.descoped.dc.core.limits.GateTest.URL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the host limiter keeps of a host in a host state store, on plain values and given clocks: a new registry on
 * the same store stands for a restart of the server. A block is written before the request that met it fails, and
 * holds after a restart until its time or its clear; what was learned starts the host where it was, and a ceiling
 * rises again after the forget time; learning is written at most once a minute, and when a gate is dropped; a store
 * that fails neither fails a run nor stops the limiter; a slow store holds no run on another host.
 */
class HostStateKeptTest {

    static final Instant START = Instant.parse("2026-12-06T10:00:00Z");

    // the monotonic clock and the wall clock, moved together
    static final class Time {
        final AtomicLong nanos = new AtomicLong(1_000_000_000L);
        final AtomicReference<Instant> wall = new AtomicReference<>(START);
        final Clocks clocks = new Clocks(nanos::get, wall::get);

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
            wall.set(wall.get().plus(duration));
        }
    }

    // a store in memory whose every call for one host waits until it is let go
    static final class Slow implements HostStateStore {
        final MemoryHostStateStore kept = new MemoryHostStateStore();
        final String host;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch go = new CountDownLatch(1);

        Slow(String host) {
            this.host = host;
        }

        @Override
        public String name() {
            return "slow";
        }

        @Override
        public Optional<StoredHost> load(String host) {
            hold(host);
            return kept.load(host);
        }

        @Override
        public void save(String host, StoredHost state) {
            hold(host);
            kept.save(host, state);
        }

        @Override
        public boolean delete(String host) {
            hold(host);
            return kept.delete(host);
        }

        @Override
        public List<String> hosts() {
            return kept.hosts();
        }

        @Override
        public int count() {
            return kept.count();
        }

        @Override
        public int deleteStale(Instant writtenBefore, Instant now) {
            return kept.deleteStale(writtenBefore, now);
        }

        @Override
        public Budget update(String key, UnaryOperator<Budget> change) {
            hold(key);
            return kept.update(key, change);
        }

        @Override
        public Budget read(String key) {
            hold(key);
            return kept.read(key);
        }

        @Override
        public void close() {
            kept.close();
        }

        private void hold(String called) {
            if (called.equals(host)) {
                entered.countDown();
                try {
                    go.await();
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    // a store in memory that notes each call, in one list with what the runs are told
    static final class Recording implements HostStateStore {
        final MemoryHostStateStore kept = new MemoryHostStateStore();
        final List<String> calls;
        volatile boolean failing;

        Recording(List<String> calls) {
            this.calls = calls;
        }

        @Override
        public String name() {
            return "recording";
        }

        @Override
        public Optional<StoredHost> load(String host) {
            calls.add("load " + host);
            fail();
            return kept.load(host);
        }

        @Override
        public void save(String host, StoredHost state) {
            calls.add("save " + host + (state.block() == null ? "" : " with a block"));
            fail();
            kept.save(host, state);
        }

        @Override
        public boolean delete(String host) {
            calls.add("delete " + host);
            fail();
            return kept.delete(host);
        }

        @Override
        public List<String> hosts() {
            fail();
            return kept.hosts();
        }

        @Override
        public int count() {
            fail();
            return kept.count();
        }

        @Override
        public int deleteStale(Instant writtenBefore, Instant now) {
            fail();
            return kept.deleteStale(writtenBefore, now);
        }

        @Override
        public Budget update(String key, UnaryOperator<Budget> change) {
            calls.add("update " + key);
            fail();
            return kept.update(key, change);
        }

        @Override
        public Budget read(String key) {
            calls.add("read " + key);
            fail();
            return kept.read(key);
        }

        @Override
        public void close() {
            kept.close();
        }

        private void fail() {
            if (failing) {
                throw new IllegalStateException("the store is gone");
            }
        }

        long saves() {
            return calls.stream().filter(call -> call.startsWith("save ")).count();
        }
    }

    // the events a run tells, in the list the store notes its calls in
    static final class Told implements HostEvents {
        final List<String> calls;

        Told(List<String> calls) {
            this.calls = calls;
        }

        @Override
        public void hostBlocked(String host, String why, boolean last) {
            calls.add("told " + host + " blocked dc");
        }
    }

    static LimitSettings settings(Duration forget) {
        return LimitSettings.of(Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofMinutes(10), false, 2,
                forget);
    }

    static void answer(RunLimits limits, Time time, Outcome outcome, String why) throws InterruptedException {
        RunLimits.Pass pass = limits.enter(URL);
        time.advance(Duration.ofMillis(10));
        pass.answered(Answer.of(outcome, why));
        pass.close();
    }

    @Test
    @Timeout(30)
    void thatABlockIsWrittenBeforeTheRequestThatMetItFails() throws Exception {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        Recording store = new Recording(calls);
        Time time = new Time();
        HostLimiters registry = new HostLimiters(time.clocks, store);
        try (RunLimits limits = GateTest.run(registry, 2, settings(Duration.ofDays(7)), new Told(calls))) {
            RunLimits.Pass challenged = limits.enter(URL);
            challenged.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            calls.clear();
            challenged.close();
            // the request that met the block fails after its pass is closed: by then the block is written
            assertEquals(List.of("save host.test with a block", "told host.test blocked dc"), calls);
            StoredHost kept = store.kept.load(HOST).orElseThrow();
            assertEquals("BLOCKED", kept.block().why());
            assertEquals("a cf-mitigated header", kept.block().reason());
            assertEquals(START.plus(Duration.ofMinutes(15)), kept.block().until());
            assertEquals(1, kept.ceiling(), "half the limit at the block");
            assertEquals(START, kept.lastBlock());
        }
    }

    @Test
    @Timeout(30)
    void thatABlockKeptHoldsAfterARestartUntilItIsCleared() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        Time time = new Time();
        HostLimiters before = new HostLimiters(time.clocks, store);
        try (RunLimits limits = GateTest.run(before, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.OK, "status 200");
            answer(limits, time, Outcome.BLOCKED, "status 403, which the specification declares a block");
        }

        time.advance(Duration.ofMinutes(1));
        HostLimiters after = new HostLimiters(time.clocks, store);
        HostState shown = after.host(HOST).orElseThrow();
        assertTrue(shown.stored(), "kept, no gate");
        assertEquals("BLOCKED", shown.block().why());
        assertEquals(Duration.ofMinutes(14), shown.block().endsIn());
        assertEquals(List.of(HOST), after.kept().stream().map(HostState::host).toList());
        try (RunLimits limits = GateTest.run(after, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            HostBlockedException refused = assertThrows(HostBlockedException.class, () -> limits.enter(URL));
            assertEquals("The host host.test blocked dc (status 403, which the specification declares a block): its"
                    + " requests are not sent while the block is active, until"
                    + " 2026-12-06T10:15:00Z", refused.getMessage());
            assertFalse(after.host(HOST).orElseThrow().stored(), "a gate now");
            assertEquals(List.of(), after.kept(), "a host with a gate is not shown twice");
        }

        time.advance(Duration.ofMinutes(1));
        HostLimiters again = new HostLimiters(time.clocks, store);
        assertTrue(again.clearBlock(HOST), "a block kept is cleared in the store");
        assertFalse(again.clearBlock(HOST), "once");
        assertNull(store.load(HOST).orElseThrow().block());
        try (RunLimits limits = GateTest.run(again, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            RunLimits.Pass probe = limits.enter(URL);
            assertEquals(1, again.host(HOST).orElseThrow().limit(), "it probes with one at once");
            probe.answered(Answer.of(Outcome.OK, "status 200"));
            probe.close();
        }
    }

    @Test
    @Timeout(30)
    void thatABlockPastItsTimeIsNotKeptAndTheHostProbes() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        Time time = new Time();
        HostLimiters before = new HostLimiters(time.clocks, store);
        try (RunLimits limits = GateTest.run(before, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
        }
        time.advance(Duration.ofMinutes(16));
        HostLimiters after = new HostLimiters(time.clocks, store);
        assertNull(after.host(HOST).orElseThrow().block());
        try (RunLimits limits = GateTest.run(after, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.OK, "status 200");
            HostState state = after.host(HOST).orElseThrow();
            assertEquals(2, state.ceiling(), "the ceiling the block left holds");
            assertTrue(state.limit() <= 2, "within it: " + state.limit());
        }
    }

    // the count of a host's blocks outlives a restart and the end of the block: the next block is the second
    @Test
    @Timeout(30)
    void thatTheCountOfBlocksOutlivesARestart() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        Time time = new Time();
        HostLimiters before = new HostLimiters(time.clocks, store);
        try (RunLimits limits = GateTest.run(before, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
            assertEquals(1, before.host(HOST).orElseThrow().block().count());
        }
        assertEquals(1, store.load(HOST).orElseThrow().blocks());

        time.advance(Duration.ofMinutes(16));
        HostLimiters after = new HostLimiters(time.clocks, store);
        assertNull(after.host(HOST).orElseThrow().block(), "the block ended");
        try (RunLimits limits = GateTest.run(after, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
            assertEquals(2, after.host(HOST).orElseThrow().block().count(), "the second block of the host");
        }
        StoredHost kept = store.load(HOST).orElseThrow();
        assertEquals(2, kept.blocks());
        assertEquals(2, kept.block().count());
    }

    // the forget time is the registry's, given with its store: a run's settings never replace it
    @Test
    @Timeout(30)
    void thatARunsForgetTimeDoesNotReplaceTheRegistrys() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        Time time = new Time();
        HostLimiters before = new HostLimiters(time.clocks, store);
        before.useStore(store, Duration.ofDays(7));
        try (RunLimits limits = GateTest.run(before, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
        }
        time.advance(Duration.ofDays(2));
        HostLimiters after = new HostLimiters(time.clocks, store);
        after.useStore(store, Duration.ofDays(7));
        try (RunLimits other = RunLimits.of(after, java.util.Map.of(), 4, settings(Duration.ofHours(1)),
                new GateTest.Recorded())) {
            other.enter("https://other.test/").close();
        }
        assertEquals(2, after.host(HOST).orElseThrow().ceiling(), "kept: two days is within the registry's week");
    }

    // no call of the store is made under the registry's lock: a run that waits for the store on one host holds no run
    // on another
    @Test
    @Timeout(30)
    void thatASlowStoreHoldsNoRunOnAnotherHost() throws Exception {
        Slow store = new Slow("slow.test");
        Time time = new Time();
        HostLimiters registry = new HostLimiters(time.clocks, store);
        LimitSettings settings = settings(Duration.ofDays(7));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread slow = Thread.ofVirtual().start(() -> {
            try (RunLimits limits = RunLimits.of(registry, java.util.Map.of(), 4, settings, new GateTest.Recorded())) {
                limits.enter("https://slow.test/").close();
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        assertTrue(store.entered.await(10, TimeUnit.SECONDS), "the run on slow.test waits for the store");
        CountDownLatch other = new CountDownLatch(1);
        Thread fast = Thread.ofVirtual().start(() -> {
            try (RunLimits limits = RunLimits.of(registry, java.util.Map.of(), 4, settings, new GateTest.Recorded())) {
                limits.enter("https://fast.test/").close();
                other.countDown();
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        boolean joined = other.await(10, TimeUnit.SECONDS);
        assertTrue(slow.isAlive(), "the run on slow.test still waits for the store");
        assertEquals(List.of("fast.test"), registry.hosts().stream().map(HostState::host).toList(),
                "the registry answers while the store is held");
        store.go.countDown();
        slow.join();
        fast.join();
        assertTrue(joined, "the run on fast.test joined its host while the store held slow.test");
        assertNull(failure.get());
        assertEquals(List.of("fast.test", "slow.test"), registry.hosts().stream().map(HostState::host).toList());
    }

    @Test
    @Timeout(30)
    void thatALearnedCeilingRisesAgainAfterTheForgetTime() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        Time time = new Time();
        Duration forget = Duration.ofDays(7);
        HostLimiters before = new HostLimiters(time.clocks, store);
        try (RunLimits limits = GateTest.run(before, 4, settings(forget), new GateTest.Recorded())) {
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
        }
        StoredHost atBlock = store.load(HOST).orElseThrow();
        assertEquals(2, atBlock.ceiling());

        time.advance(Duration.ofDays(1));
        HostLimiters day = new HostLimiters(time.clocks, store);
        assertEquals(2, day.host(HOST).orElseThrow().ceiling(), "it survives a restart");
        try (RunLimits limits = GateTest.run(day, 8, settings(forget), new GateTest.Recorded())) {
            answer(limits, time, Outcome.OK, "status 200");
            assertEquals(2, day.host(HOST).orElseThrow().ceiling());
            // in memory too, the ceiling rises again after the forget time without a block
            time.advance(forget);
            answer(limits, time, Outcome.OK, "status 200");
            assertNull(day.host(HOST).orElseThrow().ceiling());
        }

        Time later = new Time();
        later.wall.set(START.plus(forget).plusSeconds(1));
        HostLimiters week = new HostLimiters(later.clocks, store);
        store.save(HOST, atBlock.writtenAt(START.plus(Duration.ofDays(1))));
        assertEquals(Optional.empty(), Optional.ofNullable(week.host(HOST).orElseThrow().ceiling()),
                "dropped when read, a week after the block");

        later.wall.set(START.plus(Duration.ofDays(1)).plus(forget.multipliedBy(2)).plusSeconds(1));
        HostLimiters gone = new HostLimiters(later.clocks, store);
        assertEquals(Optional.empty(), gone.host(HOST), "not written for twice the forget time: forgotten");
        try (RunLimits limits = GateTest.run(gone, 8, settings(forget), new GateTest.Recorded())) {
            limits.enter(URL).close();
        }
        assertTrue(store.load(HOST).isEmpty() || store.load(HOST).orElseThrow().ceiling() == null,
                "the gate started from nothing");
    }

    @Test
    @Timeout(30)
    void thatLearningIsWrittenAtMostOnceAMinuteAndWhenTheGateIsDropped() throws Exception {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        Recording store = new Recording(calls);
        Time time = new Time();
        HostLimiters registry = new HostLimiters(time.clocks, store);
        LimitSettings settings = settings(Duration.ofDays(7));
        try (RunLimits limits = GateTest.run(registry, 4, settings, new GateTest.Recorded())) {
            for (int i = 0; i < 20; i++) {
                answer(limits, time, Outcome.OK, "status 200");
                time.advance(Duration.ofSeconds(2));
            }
            assertEquals(1, store.saves(), "the first change at once, then nothing within the minute: " + calls);
            time.advance(Duration.ofSeconds(30));
            answer(limits, time, Outcome.BUSY, "status 503");
            assertEquals(2, store.saves(), "a minute later, a change is written");
            answer(limits, time, Outcome.OK, "status 200");
            time.advance(Duration.ofSeconds(11));
            answer(limits, time, Outcome.OK, "status 200");
        }
        long saves = store.saves();
        time.advance(Duration.ofMinutes(11));
        try (RunLimits other = RunLimits.of(registry, java.util.Map.of(), 4, settings, new GateTest.Recorded())) {
            other.enter("https://other.test/").close();
        }
        assertTrue(store.saves() > saves, "what changed since is written when the gate is dropped: " + calls);
        assertEquals(List.of("other.test"), registry.hosts().stream().map(HostState::host).toList());
        assertTrue(calls.stream().noneMatch(call -> call.contains("/")), "a host name alone, never a URL");
    }

    @Test
    @Timeout(30)
    void thatAStoreThatFailsNeitherFailsARunNorStopsTheLimiter() throws Exception {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        Recording store = new Recording(calls);
        store.failing = true;
        Time time = new Time();
        HostLimiters registry = new HostLimiters(time.clocks, store);
        try (RunLimits limits = GateTest.run(registry, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.OK, "status 200");
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
            assertThrows(HostBlockedException.class, () -> limits.enter(URL),
                    "the limiter goes on in memory: the block holds");
            assertEquals("BLOCKED", registry.host(HOST).orElseThrow().block().why());
        }
        HostLimiters.StoreState health = registry.store();
        assertEquals("recording", health.name());
        assertEquals(-1, health.hosts());
        assertTrue(health.failures() >= 3, "the read, the writes and the count: " + health.failures());
        assertEquals(List.of(), registry.kept());
    }

    @Test
    void thatAStoreGivenIsUsedUntilItIsReleasedAndWhatWasLearnedGoesToIt() throws Exception {
        Time time = new Time();
        MemoryHostStateStore own = new MemoryHostStateStore();
        HostLimiters registry = new HostLimiters(time.clocks, own);
        MemoryHostStateStore given = new MemoryHostStateStore();
        registry.useStore(given, Duration.ofDays(7));
        registry.useStore(given, Duration.ofDays(7));
        try (RunLimits limits = GateTest.run(registry, 4, settings(Duration.ofDays(7)), new GateTest.Recorded())) {
            answer(limits, time, Outcome.BLOCKED, "a cf-mitigated header");
        }
        assertTrue(given.load(HOST).isPresent());
        assertEquals("memory", registry.store().name());
        assertEquals(1, registry.store().hosts());
        registry.releaseStore(given);
        assertEquals(1, registry.hosts().size(), "still given once: the gate stays");
        registry.releaseStore(given);
        assertEquals(List.of(), registry.hosts(), "released: the gate no run uses is dropped");
        assertEquals(0, registry.store().hosts(), "the registry's own store again");
        assertTrue(own.hosts().isEmpty());
        registry.releaseStore(given);
    }
}
