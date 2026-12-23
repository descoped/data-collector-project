package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.testkit.simulator.Capacity;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

import static io.descoped.dc.core.limits.GateTest.HOST;
import static io.descoped.dc.core.limits.GateTest.URL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Three instances of dc in one JVM, each a registry of host limiters with its own lease on one shared store (in
 * memory), against the capacity model: together they stay within the budget of the host; one that stops hands its
 * share to the others within a lease; one that is killed loses its lease by expiry; a block met by one pauses the
 * others within one lease; a store that cannot be reached drops each to the safe share, and back when it returns.
 * Where the attempts run (real virtual threads), the leases are renewed on the real clock with a short lease, and
 * what follows from a renewal is awaited in a wide band, so a slow machine with one processor holds them; where the
 * renewal alone decides (a block), the clock is injected and the test renews. The exact rules of the shares are
 * LeasesTest's.
 */
class SharedHostsTest {

    static final Duration FORGET = Duration.ofDays(7);
    static final Duration LEASE = Duration.ofMillis(100);
    static final Duration BAND = Duration.ofSeconds(20);
    static final int BUDGET = 6;
    static final LimitSettings SETTINGS = LimitSettings.of(Duration.ofMinutes(5), Duration.ofMinutes(15),
            Duration.ofMinutes(10), false, 2, FORGET);
    static final HostRules CAPPED = new HostRules(new Caps(BUDGET, null, null, null), null, Signals.NONE);

    // a shared store whose reads and writes can be made to fail, as a database that cannot be reached
    static final class Reachable implements HostStateStore {
        final MemoryHostStateStore kept = new MemoryHostStateStore(100, true);
        final AtomicBoolean down = new AtomicBoolean();

        @Override
        public String name() {
            return "shared";
        }

        @Override
        public boolean shared() {
            return true;
        }

        @Override
        public Optional<StoredHost> load(String host) {
            reach();
            return kept.load(host);
        }

        @Override
        public void save(String host, StoredHost state) {
            reach();
            kept.save(host, state);
        }

        @Override
        public boolean delete(String host) {
            reach();
            return kept.delete(host);
        }

        @Override
        public List<String> hosts() {
            reach();
            return kept.hosts();
        }

        @Override
        public int count() {
            reach();
            return kept.count();
        }

        @Override
        public int deleteStale(Instant writtenBefore, Instant now) {
            reach();
            return kept.deleteStale(writtenBefore, now);
        }

        @Override
        public Budget update(String key, UnaryOperator<Budget> change) {
            reach();
            return kept.update(key, change);
        }

        @Override
        public Budget read(String key) {
            reach();
            return kept.read(key);
        }

        @Override
        public void close() {
            // nothing held
        }

        private void reach() {
            if (down.get()) {
                throw new IllegalStateException("the database cannot be reached");
            }
        }
    }

    // what the attempts of every instance have in flight at the host together, the most of it, and a failure
    static final class Host {
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger most = new AtomicInteger();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
    }

    // an instance: its registry, a run on the host, and the attempts it sends
    static final class Instance {
        final HostLimiters registry;
        final RunLimits run;
        final List<Thread> senders = new ArrayList<>();
        final AtomicInteger sent = new AtomicInteger();

        Instance(HostLimiters registry, HostRules rules) {
            this(registry, rules, HostEvents.NONE);
        }

        Instance(HostLimiters registry, HostRules rules, HostEvents events) {
            this.registry = registry;
            this.run = RunLimits.of(registry, Map.of(HOST, rules), 8, SETTINGS, events);
        }

        // eight attempts at a time, each in flight as long as the host takes at its load
        void send(Host host, IntFunction<Duration> latency) {
            for (int i = 0; i < 8; i++) {
                senders.add(Thread.ofVirtual().start(() -> {
                    try {
                        while (!Thread.currentThread().isInterrupted()) {
                            RunLimits.Pass pass = run.enter(URL);
                            try {
                                int now = host.inFlight.incrementAndGet();
                                host.most.accumulateAndGet(now, Math::max);
                                Thread.sleep(latency.apply(now));
                                pass.answered(Answer.of(Outcome.OK, "status 200"));
                                sent.incrementAndGet();
                            } finally {
                                host.inFlight.decrementAndGet();
                                pass.close();
                            }
                        }
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    } catch (HostBlockedException _) {
                        // the host blocked dc: this sender is done
                    } catch (Throwable e) {
                        host.failure.compareAndSet(null, e);
                    }
                }));
            }
        }

        // its attempts stop, and its run ends
        void stop() throws InterruptedException {
            senders.forEach(Thread::interrupt);
            for (Thread sender : senders) {
                sender.join();
            }
            senders.clear();
            run.close();
        }

        HostState host() {
            return registry.host(HOST).orElseThrow();
        }
    }

    // an instance whose leases are renewed on the real clock by a thread of its own
    static Instance renewing(HostStateStore store) {
        HostLimiters registry = new HostLimiters();
        registry.useStore(store, FORGET, new Sharing("", LEASE));
        return new Instance(registry, CAPPED);
    }

    static Instance renewing(HostStateStore store, HostRules rules) {
        HostLimiters registry = new HostLimiters();
        registry.useStore(store, FORGET, new Sharing("", LEASE));
        return new Instance(registry, rules);
    }

    // an instance on the real clock that renews only when the test says: it can be killed
    static Instance renewedByTest(HostStateStore store) {
        HostLimiters registry = new HostLimiters(Clocks.SYSTEM, new MemoryHostStateStore());
        registry.shareWithoutRenewer(store, FORGET, new Sharing("", LEASE));
        return new Instance(registry, CAPPED);
    }

    // an instance on an injected clock, renewed by the test, with what its run says of the host
    static Instance onClock(HostStateKeptTest.Time time, HostStateStore store, HostRules rules) {
        HostLimiters registry = new HostLimiters(time.clocks, new MemoryHostStateStore());
        registry.shareWithoutRenewer(store, FORGET, new Sharing("", Duration.ofSeconds(10)));
        return new Instance(registry, rules);
    }

    // waits until a condition holds, within the band
    static void eventually(String what, BooleanSupplier holds) throws InterruptedException {
        long until = System.nanoTime() + BAND.toNanos();
        while (!holds.getAsBoolean()) {
            if (System.nanoTime() - until > 0) {
                throw new AssertionError("Not within " + BAND + ": " + what);
            }
            Thread.sleep(20);
        }
    }

    static List<Integer> shares(List<Instance> instances) {
        return instances.stream().map(instance -> instance.registry.host(HOST).map(HostState::share).orElse(-1))
                .toList();
    }

    static Capacity capacity() {
        return Capacity.of(8, Duration.ofMillis(2), request -> ScriptedSource.Answer.text(200, "{}"));
    }

    static IntFunction<Duration> answeredBy(Capacity model) {
        return load -> model.answer(new ScriptedSource.Received("GET", "/", Map.of(), new byte[0], Instant.now(), 0,
                load)).delay();
    }

    // three instances, each with eight attempts at a time on a host of capacity 8, whose budget is 6 at once:
    // together they never have more than 6 in flight, the host is never pressed past its capacity, and each is served
    @Test
    @Timeout(60)
    void thatThreeInstancesTogetherStayWithinTheBudget() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        Capacity model = capacity();
        Host host = new Host();
        List<Instance> instances = new ArrayList<>();
        try {
            for (int i = 0; i < 3; i++) {
                instances.add(renewing(store));
            }
            instances.forEach(instance -> instance.send(host, answeredBy(model)));
            eventually("each instance is served", () -> instances.stream().allMatch(one -> one.sent.get() > 20));
            eventually("fair parts", () -> shares(instances).equals(List.of(2, 2, 2)));
        } finally {
            for (Instance instance : instances) {
                instance.stop();
                instance.registry.releaseStore(store);
            }
        }
        assertNull(host.failure.get());
        assertTrue(host.most.get() <= BUDGET, "at most the budget in flight together: " + host.most.get());
        assertEquals(0, model.busy(), "the host was never pressed past its capacity");
        assertTrue(store.update(HOST, UnaryOperator.identity()).leases().isEmpty(), "each gave its lease back");
    }

    // an instance that stops gives its lease back, and the others take its part at their next renewals; one that is
    // killed keeps its lease until it expires, three lease periods after its last renewal, and then its part is theirs
    @Test
    @Timeout(120)
    void thatAStoppedInstanceHandsItsShareOnAndAKilledOneLosesItByExpiry() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        Host host = new Host();
        List<Instance> two = List.of(renewing(store), renewing(store));
        Instance stopped = renewing(store);
        try {
            List<Instance> three = List.of(two.get(0), two.get(1), stopped);
            three.forEach(instance -> instance.send(host, load -> Duration.ofMillis(2)));
            eventually("fair parts", () -> shares(three).equals(List.of(2, 2, 2)));
            assertEquals(3, two.getFirst().host().instances());

            stopped.stop();
            stopped.registry.releaseStore(store);
            assertFalse(store.update(HOST, UnaryOperator.identity()).lease(stopped.registry.instance()).isPresent(),
                    "it gave its lease back");
            eventually("its part is the others'", () -> shares(two).equals(List.of(3, 3)));

            Instance killed = renewedByTest(store);
            killed.send(host, load -> Duration.ofMillis(2));
            List<Instance> withKilled = List.of(two.get(0), two.get(1), killed);
            eventually("fair parts with the one to be killed", () -> {
                killed.registry.renewDue();
                return shares(withKilled).equals(List.of(2, 2, 2));
            });
            // killed: it renews no more, and its attempts end
            killed.senders.forEach(Thread::interrupt);
            Instant expires = store.update(HOST, UnaryOperator.identity()).lease(killed.registry.instance())
                    .orElseThrow().expires();
            eventually("its part is the others' once its lease expired", () -> shares(two).equals(List.of(3, 3)));
            assertFalse(Instant.now().isBefore(expires), "not before its lease expired");
            assertEquals(2, two.getFirst().host().instances());
            killed.stop();
        } finally {
            for (Instance instance : two) {
                instance.stop();
                instance.registry.releaseStore(store);
            }
        }
        assertNull(host.failure.get());
        assertTrue(host.most.get() <= BUDGET, "at most the budget in flight together: " + host.most.get());
    }

    // a block one instance meets is written at once; a gate made later starts blocked, and one made before takes it at
    // its next renewal; an operator's clear is taken the same way
    @Test
    @Timeout(30)
    void thatABlockMetByOnePausesTheOthersWithinOneLease() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        Instance before = onClock(time, store, HostRules.NONE);
        Instance meets = onClock(time, store, HostRules.NONE);
        try {
            before.run.enter(URL).close();
            meets.run.enter(URL).close();
            RunLimits.Pass challenged = meets.run.enter(URL);
            challenged.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            challenged.close();
            assertNotNull(store.load(HOST).orElseThrow().block(), "written at once, before the request fails");
            assertNotNull(meets.host().block());
            assertNull(before.host().block(), "not before its renewal");

            Instance later = onClock(time, store, HostRules.NONE);
            HostBlockedException refused = assertThrows(HostBlockedException.class, () -> later.run.enter(URL));
            assertTrue(refused.getMessage().contains("a cf-mitigated header"), refused.getMessage());
            later.stop();

            time.advance(Duration.ofSeconds(10));
            before.registry.renewDue();
            assertNotNull(before.host().block(), "within one lease");
            HostBlockedException paused = assertThrows(HostBlockedException.class, () -> before.run.enter(URL));
            assertTrue(paused.getMessage().contains("received by another instance"), paused.getMessage());

            // an operator clears it in the store: the others clear it at their next renewal
            assertTrue(meets.registry.clearBlock(HOST));
            assertNull(meets.host().block());
            assertNull(store.load(HOST).orElseThrow().block());
            time.advance(Duration.ofSeconds(10));
            before.registry.renewDue();
            assertNull(before.host().block(), "cleared for every instance");
            // the block left a ceiling, which the two share; both are idle, so each holds no part until an attempt
            // waits: then it renews within a second and is granted one
            AtomicReference<Throwable> failed = new AtomicReference<>();
            Thread probe = Thread.ofVirtual().start(() -> {
                try {
                    before.run.enter(URL).close();
                } catch (Throwable e) {
                    failed.set(e);
                }
            });
            eventually("the probe is sent", () -> {
                time.advance(Duration.ofSeconds(1));
                meets.registry.renewDue();
                before.registry.renewDue();
                return !probe.isAlive();
            });
            assertNull(failed.get());
            assertEquals(4, store.load(HOST).orElseThrow().ceiling(), "half the limit at the block, the lowest seen");
        } finally {
            before.stop();
            meets.stop();
        }
    }

    // a window that ends while the lease is renewed (the renewal gives the controller new caps, and the window has
    // lasted its longest) has no run to be told to: it waits in the controller, and is told once, through the run,
    // with its next answer
    @Test
    @Timeout(30)
    void thatAWindowThatEndsDuringARenewalIsToldWithTheNextAnswer() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        List<LimitWindow> told = new CopyOnWriteArrayList<>();
        HostLimiters registry = new HostLimiters(time.clocks, new MemoryHostStateStore());
        registry.shareWithoutRenewer(store, FORGET, new Sharing("", Duration.ofSeconds(10)));
        Instance one = new Instance(registry, CAPPED, new HostEvents() {
            @Override
            public void limitWindowEnded(String host, LimitWindow window) {
                told.add(window);
            }
        });
        try {
            RunLimits.Pass first = one.run.enter(URL);
            first.answered(Answer.of(Outcome.OK, "status 200"));
            first.close();
            assertEquals(List.of(), told, "one answer does not end a window");

            time.advance(Duration.ofSeconds(11));
            registry.renewDue();
            assertEquals(List.of(), told, "the renewal ended the window, and has no run to tell it to");

            RunLimits.Pass next = one.run.enter(URL);
            next.answered(Answer.of(Outcome.OK, "status 200"));
            next.close();
            assertEquals(1, told.size(), "told once, with the next attempt: " + told);
            assertEquals(1, told.getFirst().answers(), "the window of the first answer");
            assertTrue(told.getFirst().lasted().compareTo(Duration.ofSeconds(10)) >= 0, told::toString);
        } finally {
            one.stop();
        }
    }

    // a store that cannot be reached drops each instance to the safe share, one request at a time, 
    // and back when it returns;
    // the outage is seen in the store's health
    @Test
    @Timeout(120)
    void thatAStoreThatCannotBeReachedDropsEachToTheSafeShare() throws Exception {
        Reachable store = new Reachable();
        Host host = new Host();
        List<Instance> instances = List.of(renewing(store), renewing(store), renewing(store));
        try {
            instances.forEach(instance -> instance.send(host, load -> Duration.ofMillis(2)));
            eventually("fair parts", () -> shares(instances).equals(List.of(2, 2, 2)));
            assertTrue(instances.getFirst().registry.store().reachable());

            store.down.set(true);
            eventually("each in its safe share", () -> instances.stream().allMatch(one -> one.host().fallback()
                    && one.host().limit() == 1));
            for (Instance instance : instances) {
                HostLimiters.StoreState health = instance.registry.store();
                assertFalse(health.reachable(), "seen in the health");
                assertEquals(1, health.fallback());
            }
            Thread.sleep(200);
            host.most.set(host.inFlight.get());
            Thread.sleep(300);
            assertTrue(host.most.get() <= 3, "one at once each, never more: " + host.most.get());

            store.down.set(false);
            eventually("back to their shares", () -> shares(instances).equals(List.of(2, 2, 2))
                    && instances.stream().noneMatch(one -> one.host().fallback()));
            instances.forEach(instance -> assertTrue(instance.registry.store().reachable()));
        } finally {
            for (Instance instance : instances) {
                instance.stop();
                instance.registry.releaseStore(store);
            }
        }
        assertNull(host.failure.get());
    }

    // more instances than the host's at once: some hold no part, and in an outage they stay at none, so together the
    // instances never have more at once than the host's cap says
    @Test
    @Timeout(120)
    void thatAnOutageNeverRaisesAnInstanceWhoseShareWasNothing() throws Exception {
        Reachable store = new Reachable();
        Host host = new Host();
        HostRules twoAtOnce = new HostRules(new Caps(2, null, null, null), null, Signals.NONE);
        List<Instance> instances = List.of(renewing(store, twoAtOnce), renewing(store, twoAtOnce),
                renewing(store, twoAtOnce), renewing(store, twoAtOnce));
        try {
            instances.forEach(instance -> instance.send(host, load -> Duration.ofMillis(2)));
            eventually("every instance joined", () -> shares(instances).stream().allMatch(share -> share >= 0));
            eventually("the cap is divided", () -> instances.stream().mapToInt(one -> Math.max(0, one.host().share()))
                    .sum() == 2);

            store.down.set(true);
            eventually("each in its safe share", () -> instances.stream().allMatch(one -> one.host().fallback()));
            Thread.sleep(200);
            host.most.set(host.inFlight.get());
            Thread.sleep(300);
            assertTrue(host.most.get() <= 2, "no more at once than the cap: " + host.most.get());
        } finally {
            for (Instance instance : instances) {
                instance.stop();
                instance.registry.releaseStore(store);
            }
        }
        assertNull(host.failure.get());
    }

    // starts an attempt on a thread of its own and closes it: whether it started within the bound
    static boolean startsWithin(Instance instance, Duration bound) throws InterruptedException {
        AtomicBoolean started = new AtomicBoolean();
        Thread attempt = Thread.ofVirtual().start(() -> {
            try {
                instance.run.enter(URL).close();
                started.set(true);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        attempt.join(bound);
        attempt.interrupt();
        attempt.join();
        return started.get();
    }

    // a gate in use while its shared store is released into one that is not shared goes on starting attempts: giving
    // its lease back reads the gate and begins no renewal, so nothing freezes it
    @Test
    @Timeout(30)
    void thatAGateInUseKeepsStartingWhenItsSharedStoreIsReleased() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        Instance one = renewedByTest(store);
        try {
            RunLimits.Pass held = one.run.enter(URL);
            one.registry.releaseStore(store);
            assertFalse(store.update(HOST, UnaryOperator.identity()).lease(one.registry.instance()).isPresent(),
                    "its lease is given back");
            for (int i = 0; i < 5; i++) {
                assertTrue(startsWithin(one, Duration.ofSeconds(5)), "an attempt starts while one is in flight");
            }
            held.close();
            assertNull(one.host().share(), "the whole budget");
        } finally {
            one.stop();
        }
    }

    // a gate held at no part by a shared store's share starts again when the registry is given a store that is not
    // shared: every gate takes the whole budget, and the lease is given back
    @Test
    @Timeout(30)
    void thatAGateHeldAtNoPartStartsAgainOnAStoreThatIsNotShared() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        Instance first = renewedByTest(store);
        Instance held = renewedByTest(store);
        try {
            first.run.enter(URL).close();
            assertEquals(BUDGET, first.host().share(), "the first takes the whole budget");
            assertFalse(startsWithin(held, Duration.ofMillis(300)), "nothing is free for the second");
            assertEquals(0, held.host().share());

            held.registry.useStore(new MemoryHostStateStore(), FORGET);
            assertTrue(startsWithin(held, Duration.ofSeconds(5)), "it starts again");
            assertNull(held.host().share());
            assertFalse(held.host().fallback());
            assertFalse(store.update(HOST, UnaryOperator.identity()).lease(held.registry.instance()).isPresent(),
                    "its lease on the shared store is given back");
        } finally {
            first.stop();
            held.stop();
        }
    }

    // in an outage a new host's join and a block's write fail fast: each is on the safe share at once, and neither waits
    @Test
    @Timeout(30)
    void thatAnOutageIsMetAtOnceByAJoinAndABlock() throws Exception {
        Reachable store = new Reachable();
        Instance blocked = renewedByTest(store);
        try {
            blocked.run.enter(URL).close();
            store.down.set(true);
            long start = System.nanoTime();
            RunLimits.Pass pass = blocked.run.enter(URL);
            pass.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            pass.close();
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(1).toNanos(), "the block's write fails fast");
            assertTrue(blocked.host().fallback(), "the safe share");
            assertNotNull(blocked.host().block(), "the block holds here all the same");

            Instance joins = renewedByTest(store);
            start = System.nanoTime();
            joins.run.enter(URL).close();
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(1).toNanos(), "the join fails fast");
            assertTrue(joins.host().fallback());
            assertEquals(1, joins.host().limit(), "one at once");
            assertFalse(joins.registry.store().reachable());
            joins.stop();
        } finally {
            blocked.stop();
        }
    }

    // the budget key is the host and the egress: instances on different egresses each have a budget of their own
    @Test
    void thatInstancesOnDifferentEgressesHaveABudgetEach() {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters east = new HostLimiters(time.clocks, new MemoryHostStateStore());
        east.shareWithoutRenewer(store, FORGET, new Sharing("NAT-East", LEASE));
        HostLimiters west = new HostLimiters(time.clocks, new MemoryHostStateStore());
        west.shareWithoutRenewer(store, FORGET, new Sharing("nat-west", LEASE));
        east.join(HOST, new Object(), CAPPED, 8, SETTINGS, new ArrayList<>());
        west.join(HOST, new Object(), CAPPED, 8, SETTINGS, new ArrayList<>());
        assertEquals(BUDGET, east.host(HOST).orElseThrow().share(), "a budget of its own");
        assertEquals(BUDGET, west.host(HOST).orElseThrow().share());
        assertTrue(store.update("host.test@nat-east", UnaryOperator.identity()).lease(east.instance()).isPresent(),
                "the key holds the host and the egress, in lower case");
        assertTrue(store.update("host.test@nat-west", UnaryOperator.identity()).lease(west.instance()).isPresent());
        assertTrue(store.update(HOST, UnaryOperator.identity()).leases().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new Sharing("https://nat.test/?a=b", LEASE),
                "never a URL");
    }
}
