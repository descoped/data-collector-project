package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.model.api.UnitBudget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
}
