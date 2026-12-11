package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.api.model.api.UnitBudget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import static io.descoped.dc.core.limits.GateTest.HOST;
import static io.descoped.dc.core.limits.GateTest.URL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * How the budgets of a host are shared, as an operator reads it (GET /limits): two instances of dc on one shared store,
 * each on its own egress, on an injected clock, renewed by the test. The registry shows this instance's allotment
 * (from memory) and what the store keeps of the host's units (the count, the allotments of the others), by one read of
 * the host's units key that renews, grants and counts nothing; a store that cannot be read is shown as such, with what
 * the instance holds, and the limiter goes on as it did.
 */
@Timeout(60)
class SharedSharesTest {

    static final Duration LEASE = SharedBudgetsTest.LEASE;
    static final UnitBudget PER_MINUTE = SharedBudgetsTest.PER_MINUTE;
    static final UnitBudget PER_DAY = new UnitBudget(5_000, Duration.ofDays(1), true, null, null);
    static final HostRules TWO_BUDGETS = new HostRules(Caps.NONE, null, Signals.NONE, List.of(PER_MINUTE, PER_DAY),
            List.of());
    static final HostRules NO_BUDGET = new HostRules(new Caps(4, null, null, null), null, Signals.NONE);
    static final String UNITS = Allotments.key(HOST);

    // a shared store in memory that counts what is called, and can be made to fail as a database that cannot be reached
    static final class Counting implements HostStateStore {
        final MemoryHostStateStore kept = new MemoryHostStateStore(100, true);
        final AtomicBoolean down = new AtomicBoolean();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger writes = new AtomicInteger();

        @Override
        public String name() {
            return "counting";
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
            writes.incrementAndGet();
            kept.save(host, state);
        }

        @Override
        public boolean delete(String host) {
            reach();
            writes.incrementAndGet();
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
            writes.incrementAndGet();
            return kept.deleteStale(writtenBefore, now);
        }

        @Override
        public Budget update(String key, UnaryOperator<Budget> change) {
            reach();
            writes.incrementAndGet();
            return kept.update(key, change);
        }

        @Override
        public Budget read(String key) {
            reach();
            reads.incrementAndGet();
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

    static HostLimiters instance(HostStateKeptTest.Time time, HostStateStore store, String egress) {
        HostLimiters registry = new HostLimiters(time.clocks, new MemoryHostStateStore());
        registry.shareWithoutRenewer(store, SharedHostsTest.FORGET, new Sharing(egress, LEASE));
        return registry;
    }

    static RunLimits run(HostLimiters registry, HostRules rules) {
        return RunLimits.of(registry, Map.of(HOST, rules), 4, SharedBudgetsTest.SETTINGS, HostEvents.NONE);
    }

    static void spend(RunLimits run, int attempts) throws InterruptedException {
        for (int i = 0; i < attempts; i++) {
            SharedBudgetsTest.ok(run.enter(URL));
        }
    }

    static Allotment allotmentOf(HostStateStore store, HostLimiters registry, Duration window) {
        return store.read(UNITS).lease(registry.instance()).orElseThrow().allotments().stream()
                .filter(one -> one.window().equals(window)).findFirst().orElseThrow();
    }

    @Test
    void theAllotmentsAndTheCountOfTwoInstancesAreShown() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        Counting store = new Counting();
        HostLimiters east = instance(time, store, "nat-east");
        HostLimiters west = instance(time, store, "");
        try (RunLimits eastRun = run(east, TWO_BUDGETS); RunLimits westRun = run(west, TWO_BUDGETS)) {
            spend(eastRun, 5);
            time.advance(LEASE);
            east.renewDue();
            westRun.gate(HOST);
            time.advance(LEASE);
            east.renewDue();
            west.renewDue();

            HostState shown = east.host(HOST, true).orElseThrow();
            assertEquals(new HostState.Shared("nat-east", true), shown.shared());
            assertEquals(2, shown.budgets().size());
            for (HostState.BudgetState budget : shown.budgets()) {
                Allotment mine = allotmentOf(store, east, budget.window());
                Allotment theirs = allotmentOf(store, west, budget.window());
                assertEquals(mine.granted(), budget.allotment().granted(), "what the store granted this instance");
                assertEquals(0, budget.allotment().spent());
                assertEquals(mine.granted(), budget.allotment().left());
                assertEquals(Duration.ZERO, budget.allotment().renewedAgo(), "renewed just now");
                assertEquals(LEASE.multipliedBy(Leases.EXPIRES_AFTER), budget.allotment().expiresIn());
                assertEquals(1, budget.kept().others(), "the other instance's allotment");
                assertEquals(theirs.granted(), budget.kept().othersGranted());
                assertEquals(0, budget.kept().ended());
                assertEquals(Math.max(0, budget.units() - budget.kept().counted() - mine.granted()
                        - theirs.granted()), budget.kept().unallotted());
            }
            HostState.BudgetState perMinute = shown.budgets().getFirst();
            assertEquals(PER_MINUTE.window(), perMinute.window());
            assertFalse(perMinute.fixed());
            assertEquals(5, perMinute.kept().counted(), "what east spent, counted at its renewal");
            assertTrue(shown.budgets().get(1).fixed());
            assertEquals(5, shown.budgets().get(1).kept().counted());

            // east spent nothing since its last report, so it wants none, and west, renewing after it, took what nobody
            // wanted, but not the floors: a grant holds at most 210 (two periods of 10 s at 600 a minute and a burst
            // of 10), and every live lease is owed a floor of one burst (10, less than an equal part among three),
            // east its own and one more that may join, so west holds 210 - 10 - 10
            long owedEach = Spending.burst(PER_MINUTE.units());
            long cap = 2 * PER_MINUTE.units() * LEASE.toMillis() / PER_MINUTE.window().toMillis() + owedEach;
            assertEquals(owedEach, perMinute.allotment().granted(), "east idles on its floor");
            assertEquals(owedEach, perMinute.allotment().left());
            assertEquals(cap - 2 * owedEach, perMinute.kept().othersGranted());

            // what west spends since is its allotment's, and the clock moves its times
            spend(westRun, 2);
            time.advance(Duration.ofSeconds(4));
            HostState.Allotment spent = west.host(HOST, true).orElseThrow().budgets().getFirst().allotment();
            assertEquals(cap - 2 * owedEach, spent.granted());
            assertEquals(2, spent.spent());
            assertEquals(cap - 2 * owedEach - 2, spent.left());
            assertEquals(Duration.ofSeconds(4), spent.renewedAgo());
            assertEquals(LEASE.multipliedBy(Leases.EXPIRES_AFTER).minusSeconds(4), spent.expiresIn());
            assertEquals(5, west.host(HOST, true).orElseThrow().budgets().getFirst().kept().counted(),
                    "the store counts what west spent at its next renewal");

            // the lease ended: nothing is left of the allotment, and its units are the next renewal's to count
            time.advance(LEASE.multipliedBy(Leases.EXPIRES_AFTER));
            HostState ended = east.host(HOST, true).orElseThrow();
            assertEquals(0, ended.budgets().getFirst().allotment().left());
            assertEquals(Duration.ZERO, ended.budgets().getFirst().allotment().expiresIn());
            assertEquals(0, ended.budgets().getFirst().kept().others(), "the other lease ended as well");
            assertEquals(cap - owedEach, ended.budgets().getFirst().kept().ended(),
                    "west's allotment and east's own, both counted as spent by the next renewal");

            // the other instance sees the same host from its side, and the listing gives the same
            east.renewDue();
            west.renewDue();
            HostState other = west.host(HOST, true).orElseThrow();
            assertEquals(new HostState.Shared("", true), other.shared());
            assertEquals(1, other.budgets().getFirst().kept().others());
            assertEquals(other, west.hosts(true).getFirst());
            assertEquals(0, eastRun.openPasses() + westRun.openPasses());
        }
    }

    @Test
    void aReadChangesNothingAndReadsEachHostOnce() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        Counting store = new Counting();
        HostLimiters east = instance(time, store, "nat-east");
        HostLimiters west = instance(time, store, "nat-west");
        try (RunLimits eastRun = run(east, TWO_BUDGETS); RunLimits westRun = run(west, TWO_BUDGETS)) {
            spend(eastRun, 3);
            westRun.gate(HOST);
            time.advance(LEASE);
            east.renewDue();
            west.renewDue();

            Budget before = store.kept.read(UNITS);
            Budget hostBefore = store.kept.read(HOST + "@nat-east");
            List<String> hostsBefore = store.kept.hosts();
            int countBefore = store.kept.count();
            int writes = store.writes.get();
            int reads = store.reads.get();
            assertNotNull(before.state());
            assertEquals(2, before.lease(east.instance()).orElseThrow().allotments().size());

            for (int i = 0; i < 3; i++) {
                assertEquals(2, east.host(HOST, true).orElseThrow().budgets().size());
            }
            assertEquals(reads + 3, store.reads.get(), "one read of the host's units key, whatever its budgets");
            east.hosts(true);
            west.hosts(true);
            assertEquals(reads + 5, store.reads.get(), "one read for each host of a listing");
            east.hosts(false);
            east.host(HOST, false);
            east.kept();
            assertEquals(reads + 5, store.reads.get(), "no read of the shares unless asked");

            assertEquals(writes, store.writes.get(), "nothing written, dropped or counted");
            assertEquals(before, store.kept.read(UNITS), "every lease and every count as it was");
            assertEquals(hostBefore, store.kept.read(HOST + "@nat-east"));
            assertEquals(hostsBefore, store.kept.hosts());
            assertEquals(countBefore, store.kept.count());
            assertTrue(east.host(HOST).orElseThrow().budgets().stream().allMatch(budget -> budget.kept() == null),
                    "the shares are what a read gives");
        }
    }

    @Test
    void aStoreThatCannotBeReadIsShownAsNotReadAndTheLimiterGoesOn() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        Counting store = new Counting();
        HostLimiters east = instance(time, store, "nat-east");
        try (RunLimits eastRun = run(east, TWO_BUDGETS)) {
            spend(eastRun, 3);
            time.advance(LEASE);
            east.renewDue();
            long failures = east.store().failures();
            HostState.Allotment granted = east.host(HOST, true).orElseThrow().budgets().getFirst().allotment();

            store.down.set(true);
            HostState shown = east.host(HOST, true).orElseThrow();
            assertEquals(new HostState.Shared("nat-east", false), shown.shared());
            assertEquals(2, shown.budgets().size(), "what this instance holds is still shown");
            assertEquals(granted, shown.budgets().getFirst().allotment());
            assertNull(shown.budgets().getFirst().kept());
            assertEquals(new HostState.Shared("nat-east", false), east.hosts(true).getFirst().shared());

            store.down.set(false);
            assertTrue(east.store().failures() > failures, "counted as every failure of the store is");
            assertTrue(east.store().reachable(), "a failed display read starts no outage: the leases decide it");
            assertFalse(east.host(HOST).orElseThrow().fallback());
            assertEquals(new HostState.Shared("nat-east", true), east.host(HOST, true).orElseThrow().shared());
            SharedBudgetsTest.ok(eastRun.enter(URL));
            assertEquals(0, eastRun.openPasses());
        }
    }

    @Test
    void aStoreThatIsNotSharedShowsTheBudgetWholeAndAHostWithoutBudgetsReadsNothing() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        HostLimiters alone = new HostLimiters(time.clocks, new MemoryHostStateStore());
        try (RunLimits aloneRun = run(alone, TWO_BUDGETS)) {
            spend(aloneRun, 2);
            HostState shown = alone.host(HOST, true).orElseThrow();
            assertNull(shown.shared(), "not shared");
            assertEquals(2, shown.budgets().size());
            for (HostState.BudgetState budget : shown.budgets()) {
                assertNull(budget.allotment(), "the whole budget is this instance's");
                assertNull(budget.kept());
                assertEquals(2, budget.spent());
            }
        }

        Counting store = new Counting();
        HostLimiters east = instance(time, store, "nat-east");
        try (RunLimits capped = run(east, NO_BUDGET)) {
            spend(capped, 1);
            int reads = store.reads.get();
            HostState shown = east.host(HOST, true).orElseThrow();
            assertEquals(new HostState.Shared("nat-east", null), shown.shared(), "nothing to read");
            assertEquals(List.of(), shown.budgets());
            assertEquals(reads, store.reads.get());
        }
    }
}
