package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.model.api.UnitBudget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static io.descoped.dc.core.limits.GateTest.HOST;
import static io.descoped.dc.core.limits.GateTest.URL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The units of a host's budgets shared by two instances of dc on one store, each on its own egress, on an injected
 * clock, renewed by the test: the units are the host's, under one key without the egress; what one instance spent
 * reaches the store at its renewal; the allotments and what was spent never pass the budget; a hold one instance met
 * reaches the other at its renewal, and an operator's clear ends it for both. The rules of the allotments are
 * AllotmentsTest's, and the budgets kept across crashes and outages SpendingCasesTest's.
 */
@Timeout(60)
class SharedBudgetsTest {

    static final Duration LEASE = Duration.ofSeconds(10);
    static final UnitBudget PER_MINUTE = new UnitBudget(600, Duration.ofMinutes(1), false, null, null);
    static final HostRules BUDGETED = new HostRules(Caps.NONE, null, Signals.NONE, List.of(PER_MINUTE), List.of());
    static final LimitSettings SETTINGS = LimitSettings.STANDARD.withBudgetWait(Duration.ofMillis(100));

    static HostLimiters instance(HostStateKeptTest.Time time, MemoryHostStateStore store, String egress) {
        HostLimiters registry = new HostLimiters(time.clocks, new MemoryHostStateStore());
        registry.shareWithoutRenewer(store, SharedHostsTest.FORGET, new Sharing(egress, LEASE));
        return registry;
    }

    static RunLimits run(HostLimiters registry) {
        return RunLimits.of(registry, Map.of(HOST, BUDGETED), 4, SETTINGS, HostEvents.NONE);
    }

    static void ok(RunLimits.Pass pass) {
        pass.answered(Answer.of(Outcome.OK, "status 200"));
        pass.close();
    }

    static long counted(MemoryHostStateStore store, HostStateKeptTest.Time time) {
        Budget units = store.update(Allotments.key(HOST), UnaryOperator.identity());
        if (units.state() == null) {
            return 0;
        }
        UnitWindow window = new UnitWindow(PER_MINUTE.window(), false);
        units.state().spent().forEach(spent -> window.restore(Spending.Kept.of(spent).buckets()));
        return window.spent(time.wall.get().toEpochMilli());
    }

    static long allotted(MemoryHostStateStore store) {
        return store.update(Allotments.key(HOST), UnaryOperator.identity()).leases().stream()
                .flatMap(lease -> lease.allotments().stream()).mapToLong(Allotment::granted).sum();
    }

    @Test
    void twoInstancesShareTheUnitsOfAHostWhateverTheirEgress() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters east = instance(time, store, "nat-east");
        HostLimiters west = instance(time, store, "nat-west");
        try (RunLimits eastRun = run(east); RunLimits westRun = run(west)) {
            for (int i = 0; i < 5; i++) {
                ok(eastRun.enter(URL));
            }
            Budget units = store.update(Allotments.key(HOST), UnaryOperator.identity());
            assertEquals(1, units.leases().size(), "one key of the host's units, without the egress");
            assertTrue(units.lease(east.instance()).isPresent());

            time.advance(LEASE);
            east.renewDue();
            assertEquals(5, counted(store, time), "what east spent, counted at its renewal");

            westRun.gate(HOST);
            assertEquals(2, store.update(Allotments.key(HOST), UnaryOperator.identity()).leases().size());
            assertTrue(counted(store, time) + allotted(store) <= PER_MINUTE.units(),
                    "the count and the allotments never pass the budget");
            // east renews first and gives back half of what it holds, which west takes at its renewal
            time.advance(LEASE);
            east.renewDue();
            west.renewDue();
            assertTrue(allotted(store) > 0);
            assertTrue(counted(store, time) + allotted(store) <= PER_MINUTE.units());
            ok(westRun.enter(URL));
            assertEquals(0, eastRun.openPasses() + westRun.openPasses());
        }
    }

    @Test
    void aHoldReachesTheOtherInstanceAndAClearEndsItForBoth() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters east = instance(time, store, "");
        HostLimiters west = instance(time, store, "");
        try (RunLimits eastRun = run(east); RunLimits westRun = run(west)) {
            RunLimits.Pass pass = eastRun.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofMinutes(30)), "status 429"));
            pass.close();
            westRun.gate(HOST);
            assertNotNull(store.update(Allotments.key(HOST), UnaryOperator.identity()).state().holdUntil(),
                    "written at once");
            time.advance(LEASE);
            west.renewDue();
            assertNotNull(west.host(HOST).orElseThrow().budgets().getFirst().heldFor(), "taken at its renewal");

            assertTrue(east.clearBlock(HOST));
            assertNull(store.update(Allotments.key(HOST), UnaryOperator.identity()).state().holdUntil());
            assertNull(east.host(HOST).orElseThrow().budgets().getFirst().heldFor());
            time.advance(LEASE);
            west.renewDue();
            east.renewDue();
            assertNull(west.host(HOST).orElseThrow().budgets().getFirst().heldFor(), "cleared at its renewal");
            assertNull(east.host(HOST).orElseThrow().budgets().getFirst().heldFor(), "and not met again");
        }
    }

    // a fetcher's own request under its page's place waits in the line inside the gate: the end of a renewal of the
    // units lease wakes it, so it starts at once and is not let go late, after its whole time
    @Test
    void aRequestUnderAPlaceStartsWhenARenewalOfTheUnitsEnds() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters west = instance(time, store, "");
        try (RunLimits limits = run(west)) {
            ok(limits.enter(URL));
            Gate gate = limits.gate(HOST);
            RunLimits.Pass page = limits.enter(URL);
            gate.beginUnits();
            AtomicReference<RunLimits.Pass> own = new AtomicReference<>();
            long[] waited = new long[1];
            Thread asking = Thread.ofVirtual().start(() -> {
                long begin = System.nanoTime();
                try {
                    own.set(limits.enterOwn("https://host.test/app.js", "GET", URL, Duration.ofSeconds(5)));
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                }
                waited[0] = System.nanoTime() - begin;
            });
            GateTest.await(() -> GateTest.state(west).waiting() == 1, "the request waits for the renewal");
            gate.unitsFailed();
            asking.join(Duration.ofSeconds(10));
            assertNotNull(own.get(), "it starts when the renewal ends, not after its whole time");
            assertTrue(waited[0] < Duration.ofSeconds(3).toNanos(), "it did not wait out its time: " + waited[0]);
            ok(own.get());
            page.close();
        }
    }

    // two instances on one store whose texts declare 100 and 1000 an hour on one host: the lower budget holds for
    // both, so in any hour the host gets no more than 100 together, whichever instance sends
    @Test
    void aLowerBudgetOfOneInstanceHoldsForTheTasksOfTheOther() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters strict = instance(time, store, "");
        HostLimiters loose = instance(time, store, "");
        UnitBudget low = new UnitBudget(100, Duration.ofHours(1), false, null, null);
        UnitBudget high = new UnitBudget(1000, Duration.ofHours(1), false, null, null);
        int received = 0;
        for (int tick = 0; tick < 150; tick++) {
            received += send(strict, low, 3);
            received += send(loose, high, 12);
            time.advance(LEASE);
            strict.renewDue();
            loose.renewDue();
        }
        assertTrue(received <= 100, "the host got " + received + " in under an hour, past the lower budget of 100");
        assertTrue(received > 0, "and something was sent");
    }

    // a run of the budget on the registry, sending as many as it may of at most so many, one attempt after another
    private static int send(HostLimiters registry, UnitBudget budget, int most) throws InterruptedException {
        HostRules rules = new HostRules(Caps.NONE, null, Signals.NONE, List.of(budget), List.of());
        int sent = 0;
        try (RunLimits limits = RunLimits.of(registry, Map.of(HOST, rules), 4, SETTINGS, HostEvents.NONE)) {
            for (int i = 0; i < most; i++) {
                try {
                    ok(limits.enter(URL));
                    sent++;
                } catch (HostBudgetSpentException _) {
                    break;
                }
            }
        }
        return sent;
    }

    // the instance that joins a busy one is granted its floor with its lease, before its first attempt: no attempt
    // waits for the busy one's next renewal (up to a lease period), though the busy one holds all the rest
    @Test
    void anInstanceThatJoinsStartsOnItsFloorWithoutWaitingForTheBusyOneToRenew() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters west = instance(time, store, "");
        HostLimiters east = instance(time, store, "");
        try (RunLimits westRun = run(west)) {
            for (int i = 0; i < 5; i++) {
                ok(westRun.enter(URL));
            }
            try (RunLimits eastRun = run(east)) {
                assertTrue(allotted(store) <= PER_MINUTE.units());
                for (int i = 0; i < 10; i++) {
                    ok(eastRun.enter(URL));
                }
                assertEquals(0, westRun.openPasses() + eastRun.openPasses());
            }
        }
    }

    // the busy instance renews first, and takes what it wants: the idle one, which asked for nothing for a lease
    // period, still starts at once, on the floor it was left
    @Test
    void anIdleInstanceStartsAfterTheBusyOneRenewedFirst() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostLimiters west = instance(time, store, "");
        HostLimiters east = instance(time, store, "");
        try (RunLimits westRun = run(west); RunLimits eastRun = run(east)) {
            for (int period = 0; period < 4; period++) {
                for (int i = 0; i < 10; i++) {
                    ok(westRun.enter(URL));
                    time.advance(Duration.ofMillis(100));
                }
                time.advance(LEASE.minusSeconds(1));
                west.renewDue();
                assertTrue(counted(store, time) + allotted(store) <= PER_MINUTE.units(), "after west's renewal");
                ok(eastRun.enter(URL));
                east.renewDue();
                assertTrue(counted(store, time) + allotted(store) <= PER_MINUTE.units(), "after east's renewal");
            }
            assertEquals(0, westRun.openPasses() + eastRun.openPasses());
        }
    }

    // a budget of one unit a minute and three instances: only one has the unit, nothing is granted past it, and the
    // others' attempts end their work on the host as they did
    @Test
    void aBudgetTooSmallForAFloorForEveryInstanceIsNeverGrantedPast() throws Exception {
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        MemoryHostStateStore store = new MemoryHostStateStore(100, true);
        HostRules one = new HostRules(Caps.NONE, null, Signals.NONE,
                List.of(new UnitBudget(1, Duration.ofMinutes(1), false, null, null)), List.of());
        List<HostLimiters> all = List.of(instance(time, store, ""), instance(time, store, ""),
                instance(time, store, ""));
        List<RunLimits> runs = new ArrayList<>();
        try {
            for (HostLimiters each : all) {
                runs.add(RunLimits.of(each, Map.of(HOST, one), 4, SETTINGS, HostEvents.NONE));
            }
            int started = 0;
            for (RunLimits each : runs) {
                try {
                    ok(each.enter(URL));
                    started++;
                } catch (HostBudgetSpentException _) {
                    // it has no unit
                }
                assertTrue(counted(store, time) + allotted(store) <= 1);
            }
            assertEquals(1, started);
            for (int round = 0; round < 3; round++) {
                time.advance(LEASE);
                all.forEach(HostLimiters::renewDue);
                assertTrue(counted(store, time) + allotted(store) <= 1, "round " + round);
            }
        } finally {
            runs.forEach(RunLimits::close);
        }
    }

    // made-up timings of three or four instances on one budget: each renews at a time of its own and starts what its
    // allotment allows; the count and the allotments never pass the budget, and no attempt is left open
    @Test
    void theCountAndTheAllotmentsNeverPassTheBudgetWhateverTheTimings() throws Exception {
        LimitSettings quick = LimitSettings.STANDARD.withBudgetWait(Duration.ofMillis(2));
        for (int seed = 0; seed < 6; seed++) {
            SplittableRandom random = new SplittableRandom(seed);
            HostStateKeptTest.Time time = new HostStateKeptTest.Time();
            MemoryHostStateStore store = new MemoryHostStateStore(100, true);
            int instances = random.nextInt(3, 5);
            List<HostLimiters> all = new ArrayList<>();
            List<RunLimits> runs = new ArrayList<>();
            try {
                for (int i = 0; i < instances; i++) {
                    all.add(instance(time, store, ""));
                    runs.add(RunLimits.of(all.get(i), Map.of(HOST, BUDGETED), 4, quick, HostEvents.NONE));
                    time.advance(Duration.ofMillis(random.nextLong(0, 4000)));
                }
                for (int step = 0; step < 40; step++) {
                    time.advance(Duration.ofMillis(random.nextLong(50, 6000)));
                    int i = random.nextInt(instances);
                    if (random.nextBoolean()) {
                        all.get(i).renewDue();
                    } else {
                        try {
                            ok(runs.get(i).enter(URL));
                        } catch (HostBudgetSpentException _) {
                            // its work on the host has ended: it goes on with a run of its own
                            runs.get(i).close();
                            runs.set(i, RunLimits.of(all.get(i), Map.of(HOST, BUDGETED), 4, quick, HostEvents.NONE));
                        }
                    }
                    assertTrue(counted(store, time) + allotted(store) <= PER_MINUTE.units(), "seed " + seed
                            + " step " + step);
                }
                assertEquals(0, runs.stream().mapToInt(RunLimits::openPasses).sum());
            } finally {
                runs.forEach(RunLimits::close);
            }
        }
    }
}
