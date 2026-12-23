package io.descoped.dc.core.limits;

import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.UnitBudget;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The budgets of a host as the runs on it meet them through RunLimits, on plain values: the units are the host's,
 * shared by its runs, the lower budget of one window holds, a cost line gives what an attempt spends, the source's
 * word lowers what is left, a long Retry-After holds the budget without a cut, and a wait longer than budget-wait ends
 * the run's work on the host. Each budget-wait is short and each budget long, so nothing here waits.
 */
class BudgetGateTest {

    private static final String URL = GateTest.URL;
    private static final String HOST = GateTest.HOST;
    private static final LimitSettings SHORT_WAIT = LimitSettings.STANDARD.withBudgetWait(Duration.ofMillis(100));

    private static RunLimits run(HostLimiters registry, List<UnitBudget> budgets, List<Cost> costs,
                                 LimitSettings settings, HostEvents events) {
        return RunLimits.of(registry, Map.of(HOST, new HostRules(Caps.NONE, null, Signals.NONE, budgets, costs)), 4,
                settings, events);
    }

    private static UnitBudget perMinute(int units) {
        return new UnitBudget(units, Duration.ofMinutes(1), false, null, null);
    }

    private static void ok(RunLimits.Pass pass) {
        pass.answered(Answer.of(Outcome.OK, "status 200"));
        pass.close();
    }

    // a budget of 2 a minute spends 1 at once (its burst) and then one every 30 seconds: a second run on the host
    // spends of the same count, so its attempt would wait past budget-wait, and its work on the host ends; every
    // later attempt of it fails at once
    @Test
    void theUnitsAreTheHostsAndARunWhoseWaitIsTooLongEndsItsWorkThere() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits first = run(registry, List.of(perMinute(2)), List.of(), SHORT_WAIT, HostEvents.NONE);
             RunLimits second = run(registry, List.of(perMinute(2)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            ok(first.enter(URL));
            HostBudgetSpentException spent = assertThrows(HostBudgetSpentException.class, () -> second.enter(URL));
            assertTrue(spent.getMessage().contains("data.collector.limits.budget-wait"), spent::getMessage);
            assertTrue(spent.getMessage().contains("its budget per 1m"), spent::getMessage);
            assertEquals(HOST, spent.host());
            HostBudgetSpentException again = assertThrows(HostBudgetSpentException.class, () -> second.enter(URL));
            assertEquals(spent.getMessage(), again.getMessage(), "a later request says why the work ended");
            assertEquals(0, first.openPasses() + second.openPasses());
        }
    }

    // a run that declares 600 a minute (a burst of 10) and one that declares 60 (a burst of 1) on one host: the lower
    // holds, so a second attempt waits a second for its unit, past the short budget-wait
    @Test
    void theLowerBudgetOfOneWindowHolds() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits generous = run(registry, List.of(perMinute(600)), List.of(), SHORT_WAIT, HostEvents.NONE);
             RunLimits strict = run(registry, List.of(perMinute(60)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            ok(strict.enter(URL));
            assertThrows(HostBudgetSpentException.class, () -> generous.enter(URL));
        }
        HostLimiters alone = new HostLimiters();
        try (RunLimits generous = run(alone, List.of(perMinute(600)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            for (int i = 0; i < 10; i++) {
                ok(generous.enter(URL));
            }
        }
    }

    // a cost line of 5 for one path: an attempt there spends 5 of a budget of 300 a minute (a burst of 5), so a second
    // attempt anywhere waits for the rate clock; one above the budget never starts
    @Test
    void aCostLineGivesWhatAnAttemptSpends() throws Exception {
        HostLimiters registry = new HostLimiters();
        List<Cost> costs = List.of(new Cost(5, null, "get", "/docs/*"), new Cost(400, null, null, "/huge"));
        try (RunLimits limits = run(registry, List.of(perMinute(300)), costs, SHORT_WAIT, HostEvents.NONE)) {
            RunLimits.Pass pass = limits.enter(URL, "GET");
            assertEquals(costs.getFirst(), pass.cost());
            ok(pass);
            assertThrows(HostBudgetSpentException.class, () -> limits.enter("https://host.test/other", "GET"));
        }
        HostLimiters other = new HostLimiters();
        try (RunLimits limits = run(other, List.of(perMinute(300)), costs, SHORT_WAIT, HostEvents.NONE)) {
            RunLimits.Pass post = limits.enter(URL, "POST");
            assertNull(post.cost(), "the line is for get only");
            ok(post);
            HostBudgetSpentException huge = assertThrows(HostBudgetSpentException.class,
                    () -> limits.enter("https://host.test/huge", "GET"));
            assertTrue(huge.getMessage().contains("costs more units than the budget has"), huge::getMessage);
        }
    }

    // the source says nothing is left until it renews in an hour: the next attempt would wait past budget-wait. Said
    // in a login's answer or not, the word is the caller's to read; the gate takes what it is told
    @Test
    void theSourcesWordLowersWhatIsLeft() throws Exception {
        HostLimiters registry = new HostLimiters();
        UnitBudget budget = perMinute(6000);
        try (RunLimits limits = run(registry, List.of(budget), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(Answer.of(Outcome.OK, "status 200"));
            pass.read(0, List.of(new RunLimits.BudgetWord(budget, 0L, Instant.now().plus(Duration.ofHours(1)))));
            pass.close();
            assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL));
        }
    }

    // a 429 with a Retry-After of an hour, past the longest pause, from a host with a budget: the budget is held
    // until then, so the next attempt would wait past budget-wait; the controller read no busy answer, so it neither
    // cut the limit nor paused the host
    @Test
    void aLongRetryAfterHoldsTheBudgetWithoutACut() throws Exception {
        HostLimiters registry = new HostLimiters();
        GateTest.Recorded events = new GateTest.Recorded();
        try (RunLimits limits = run(registry, List.of(perMinute(6000)), List.of(), SHORT_WAIT, events)) {
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofHours(1)),
                    "status 429 with Retry-After"));
            pass.close();
            HostBudgetSpentException held = assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL));
            assertTrue(held.getMessage().contains("its quota, which a Retry-After reported, is spent"),
                    held::getMessage);
            assertEquals(List.of(), events.limits, "no cut");
            assertEquals(List.of(), events.paused, "no pause");
        }
        HostLimiters unbudgeted = new HostLimiters();
        GateTest.Recorded told = new GateTest.Recorded();
        try (RunLimits limits = GateTest.run(unbudgeted, 4, LimitSettings.STANDARD, told)) {
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofHours(1)),
                    "status 429 with Retry-After"));
            pass.close();
            assertFalse(told.paused.isEmpty(), "without a budget the host is paused, as before");
        }
    }

    // a budget of 1 a minute spent before a restart, within its window: a new registry on the same store knows it was
    // spent, so the next attempt would wait past budget-wait; the units and the store's form are the host's
    @Test
    void whatWasSpentOutlivesARestartWithinTheWindow() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        HostLimiters before = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(before, List.of(perMinute(1)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            ok(limits.enter(URL));
        }
        assertEquals(List.of(1L), store.load(HOST).orElseThrow().spent().getFirst().units());

        time.advance(Duration.ofSeconds(10));
        HostLimiters after = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(after, List.of(perMinute(1)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL));
        }

        time.advance(Duration.ofMinutes(2));
        HostLimiters later = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(later, List.of(perMinute(1)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            ok(limits.enter(URL));
        }
    }

    // a short forget time forgets what a host learned, never the units it spent while their window lasts: a daily
    // budget spent before an idle gap longer than twice the forget time is still spent after it
    @Test
    void whatWasSpentOutlivesAShortForgetTimeWithinItsWindow() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        LimitSettings settings = SHORT_WAIT;
        UnitBudget daily = new UnitBudget(1, Duration.ofDays(1), true, null, null);
        HostLimiters before = new HostLimiters(time.clocks, store);
        before.useStore(store, Duration.ofHours(1));
        try (RunLimits limits = run(before, List.of(daily), List.of(), settings, HostEvents.NONE)) {
            ok(limits.enter(URL));
        }
        assertEquals(List.of(1L), store.load(HOST).orElseThrow().spent().getFirst().units());

        // the idle gap is three hours, more than twice the forget time, within the day
        time.advance(Duration.ofHours(3));
        HostLimiters after = new HostLimiters(time.clocks, store);
        after.useStore(store, Duration.ofHours(1));
        try (RunLimits limits = run(after, List.of(daily), List.of(), settings, HostEvents.NONE)) {
            assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL),
                    "the unit spent three hours ago still counts");
        }
    }

    // a hold is written at once, and holds after a restart until its time
    @Test
    void aHoldOutlivesARestart() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        HostLimiters before = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(before, List.of(perMinute(6000)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofHours(1)),
                    "status 429 with Retry-After"));
            pass.close();
            assertEquals(time.wall.get().plus(Duration.ofMinutes(1)), store.load(HOST).orElseThrow().holdUntil(),
                    "at most the longest window of the host's budgets");
        }
        HostLimiters after = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(after, List.of(perMinute(6000)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL));
        }
    }

    // a Retry-After of more seconds than a long holds: the hold is bounded, the place is given back and the answer
    // told, and the next attempt ends the run's work on the host as any hold past budget-wait does
    @Test
    void aHugeRetryAfterIsBoundedAndThePlaceGivenBack() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits limits = run(registry, List.of(perMinute(6000)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            Duration huge = RetryAfter.parse("99999999999999999999", Instant.now());
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(huge), "status 429 with Retry-After"));
            pass.close();
            assertEquals(0, limits.openPasses());
            assertEquals(0, registry.openPasses());
            HostState host = registry.host(HOST).orElseThrow();
            assertEquals(0, host.inFlight());
            Duration held = host.budgets().getFirst().heldFor();
            assertTrue(held.compareTo(Duration.ofMinutes(1)) <= 0, "bounded by the window: " + held);
            assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL));
        }
    }

    // an operator's clear of a host ends a hold as it ends a block: in the gate, and in the store for a host without
    // one, and the next attempt probes the host
    @Test
    void aClearEndsAHoldInTheGateAndTheStore() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        HostStateKeptTest.Time time = new HostStateKeptTest.Time();
        HostLimiters registry = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(registry, List.of(perMinute(6000)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofMinutes(30)), "status 429"));
            pass.close();
        }
        try (RunLimits limits = run(registry, List.of(perMinute(6000)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            assertTrue(registry.clearBlock(HOST), "a hold was in force");
            ok(limits.enter(URL));
            assertNull(registry.host(HOST).orElseThrow().budgets().getFirst().heldFor());
        }
        assertNull(store.load(HOST).orElseThrow().holdUntil(), "written without it");

        HostLimiters other = new HostLimiters(time.clocks, store);
        try (RunLimits limits = run(other, List.of(perMinute(6000)), List.of(), SHORT_WAIT, HostEvents.NONE)) {
            RunLimits.Pass pass = limits.enter(URL);
            pass.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofMinutes(30)), "status 429"));
            pass.close();
        }
        HostLimiters restarted = new HostLimiters(time.clocks, store);
        assertTrue(restarted.clearBlock(HOST), "a hold kept of a host without a gate");
        assertNull(store.load(HOST).orElseThrow().holdUntil());
        assertFalse(restarted.clearBlock(HOST), "nothing in force");
    }

    // what the health shows of a budget, and what a run tells: a wait for its units and the end of its work
    @Test
    void aBudgetIsShownAndItsWaitAndEndAreTold() throws Exception {
        HostLimiters registry = new HostLimiters();
        Told told = new Told();
        try (RunLimits limits = run(registry, List.of(perMinute(60)), List.of(), SHORT_WAIT, told)) {
            ok(limits.enter(URL));
            HostState.BudgetState budget = GateTest.state(registry).budgets().getFirst();
            assertEquals(Duration.ofMinutes(1), budget.window());
            assertFalse(budget.fixed());
            assertEquals(60, budget.units());
            assertEquals(1, budget.spent());
            assertEquals(59, budget.left());
            assertEquals(1, budget.total());
            // within the window and its last bucket, a sixtieth of it
            assertTrue(budget.renewsIn().compareTo(Duration.ofSeconds(61)) <= 0, budget.renewsIn()::toString);
            assertNull(budget.sourceLeft());
            assertNull(budget.heldFor());
            assertThrows(HostBudgetSpentException.class, () -> limits.enter(URL));
            assertEquals(List.of("its budget per 1m"), told.ended);
        }
        HostLimiters waiting = new HostLimiters();
        Told waited = new Told();
        try (RunLimits limits = run(waiting, List.of(perMinute(1200)), List.of(), LimitSettings.STANDARD, waited)) {
            for (int i = 0; i < 21; i++) {
                ok(limits.enter(URL));
            }
            assertEquals(1, waited.waited.size(), "the attempt past the burst of 20 waited for its unit");
        }
    }

    // what a run tells of a host's budgets
    private static final class Told implements HostEvents {
        final List<String> waited = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final List<String> ended = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        @Override
        public void hostBudgetWaited(String host, Duration wait, String what) {
            waited.add(what);
        }

        @Override
        public void hostBudgetEnded(String host, String what) {
            ended.add(what);
        }
    }

    // the paths of cost lines: * within a segment, ** the rest, the query never matched
    @Test
    void aCostLineMatchesItsPath() {
        assertTrue(HostRules.matches("/v1/pages/*", "/v1/pages/7"));
        assertFalse(HostRules.matches("/v1/pages/*", "/v1/pages/7/x"));
        assertTrue(HostRules.matches("/v1/**", "/v1/pages/7/x"));
        assertFalse(HostRules.matches("/v1/**", "/v2/pages"));
        assertTrue(HostRules.matches("/v1/*/x", "/v1/a/x"));
        assertTrue(HostRules.matches("/graphql", "/graphql"));
        assertFalse(HostRules.matches("/graphql", "/graphql/x"));
        HostRules rules = new HostRules(Caps.NONE, null, Signals.NONE, List.of(perMinute(10)),
                List.of(new Cost(3, null, null, "/search")));
        assertEquals(3, rules.cost("GET", "https://host.test/search?q=a").units());
        assertNull(rules.cost("GET", "https://host.test/search/more"));
    }
}
