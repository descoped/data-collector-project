package io.descoped.dc.core.limits;

import io.descoped.dc.core.limits.Spending.Charge;
import io.descoped.dc.core.limits.Spending.Earliest;
import io.descoped.dc.core.limits.Spending.Key;
import io.descoped.dc.core.limits.Spending.Spend;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The budgets of a host on a virtual clock: milliseconds since the epoch, given on every call.
 */
class SpendingTest {

    static final Key MINUTE = new Key(Duration.ofMinutes(1), false);
    static final Key HOUR_FIXED = new Key(Duration.ofHours(1), true);
    // a time at the start of an hour, so fixed windows are easy to see
    static final long T0 = Duration.ofDays(20_000).toMillis();

    static Spending of(Key key, long units) {
        Spending spending = new Spending();
        spending.rules(Map.of(key, units), T0);
        return spending;
    }

    // starts attempts of a cost one after the other, each as soon as it may, until a time; the count started
    static int startUntil(Spending spending, Charge charge, long from, long until) {
        long now = from;
        int started = 0;
        while (true) {
            Earliest earliest = spending.earliest(now, charge);
            if (earliest.at() >= until) {
                return started;
            }
            now = Math.max(now, earliest.at());
            spending.spend(now, charge);
            started++;
        }
    }

    @Test
    void thatABudgetSpendsItsBurstAtOnceAndThenItsMeanRate() {
        // 600 a minute: a burst of 10, then one every 100 ms
        Spending spending = of(MINUTE, 600);
        for (int i = 0; i < 10; i++) {
            assertEquals(T0, spending.earliest(T0, Charge.ONE).at(), "within the burst");
            spending.spend(T0, Charge.ONE);
        }
        Earliest next = spending.earliest(T0, Charge.ONE);
        assertEquals(T0 + 100, next.at());
        assertEquals(MINUTE, next.by());
        // one each 100 ms after the burst: at 100 ms, 200 ms, ... up to 29.9 s
        assertEquals(299, startUntil(spending, Charge.ONE, T0, T0 + 30_000), "the mean rate after it");
    }

    @Test
    void thatARollingWindowNeverPassesItsBudgetInAnySpanOfItsLength() {
        Spending spending = of(MINUTE, 120);
        long[] starts = new long[2_000];
        int count = 0;
        long now = T0;
        Charge charge = new Charge(3, null, false);
        while (now < T0 + 300_000) {
            Earliest earliest = spending.earliest(now, charge);
            now = Math.max(now, earliest.at());
            spending.spend(now, charge);
            starts[count++] = now;
        }
        for (int i = 0; i < count; i++) {
            long units = 0;
            for (int j = i; j < count && starts[j] - starts[i] < 60_000; j++) {
                units += charge.units();
            }
            assertTrue(units <= 120, "at most 120 units in the minute from " + starts[i] + ": " + units);
        }
    }

    @Test
    void thatAFixedWindowStartsAgainAtItsBoundary() {
        UnitWindow window = new UnitWindow(Duration.ofHours(1), true);
        window.add(T0 + 10, 50);
        window.add(T0 + 3_599_999, 20);
        assertEquals(70, window.spent(T0 + 3_599_999));
        assertEquals(T0 + 3_600_000, window.freedAt(T0 + 100, 1));
        assertEquals(0, window.spent(T0 + 3_600_000));
        assertEquals(T0 + 7_200_000, window.endOf(T0 + 3_600_000));
    }

    @Test
    void thatARollingWindowFreesItsOldestBucketsFirst() {
        UnitWindow window = new UnitWindow(Duration.ofMinutes(1), false);
        window.add(T0, 10);
        window.add(T0 + 30_000, 5);
        assertEquals(15, window.spent(T0 + 59_999));
        // a unit counts until a window after the end of its bucket (a second): the first 10 are free at 61 s
        assertEquals(15, window.spent(T0 + 60_999));
        assertEquals(T0 + 61_000, window.freedAt(T0 + 40_000, 10));
        assertEquals(T0 + 91_000, window.freedAt(T0 + 40_000, 11));
        assertEquals(Long.MAX_VALUE, window.freedAt(T0 + 40_000, 16));
        assertEquals(5, window.spent(T0 + 61_000));
    }

    @Test
    void thatAFixedBudgetWaitsForItsNextWindowWhenItIsSpent() {
        Spending spending = of(HOUR_FIXED, 60_000);
        Charge big = new Charge(1_000, null, false);
        int started = startUntil(spending, big, T0, T0 + 3_600_000);
        assertEquals(60, started, "the hour's units, spent evenly");
        Earliest next = spending.earliest(T0 + 3_599_000, big);
        assertTrue(next.at() >= T0 + 3_600_000, "the next hour");
    }

    @Test
    void thatACostAboveTheBudgetNeverStarts() {
        Spending spending = of(MINUTE, 10);
        assertEquals(Long.MAX_VALUE, spending.earliest(T0, new Charge(11, null, false)).at());
    }

    @Test
    void thatWithoutABudgetEveryAttemptStartsAtOnceAndOnlyCounts() {
        Spending spending = new Spending();
        assertFalse(spending.budgeted());
        spending.spend(T0, Charge.ONE);
        assertEquals(T0, spending.earliest(T0, new Charge(1_000_000, null, false)).at());
    }

    @Test
    void thatAnAnswerAddsToTheBucketItsAttemptStartedIn() {
        Spending spending = of(MINUTE, 6_000);
        Object line = new Object();
        Charge listing = new Charge(1, line, true);
        Spend first = spending.spend(T0, listing);
        spending.answered(T0 + 200, first, 40);
        assertEquals(41, spending.views(T0 + 200).getFirst().spent());
        // a later attempt of the line holds the most one answer of it added
        Spend second = spending.spend(T0 + 300, listing);
        assertEquals(40, second.reserved());
        assertEquals(40, spending.held());
        assertEquals(6_000 - 42 - 40, spending.views(T0 + 300).getFirst().left());
        spending.answered(T0 + 400, second, 10);
        assertEquals(0, spending.held());
        assertEquals(52, spending.views(T0 + 400).getFirst().spent());
    }

    @Test
    void thatACostTheAnswerTellsReplacesTheFixedOne() {
        Spending spending = of(MINUTE, 6_000);
        Charge told = new Charge(5, new Object(), true);
        Spend spend = spending.spend(T0, told);
        // the answer says it cost 2: 3 units given back
        spending.answered(T0 + 100, spend, -3);
        assertEquals(2, spending.views(T0 + 100).getFirst().spent());
    }

    @Test
    void thatAttemptsInFlightHoldBackTheirReserveAndAnswersGiveItBack() {
        Spending spending = of(MINUTE, 6_000);
        Object line = new Object();
        Charge listing = new Charge(1, line, true);
        spending.answered(T0, spending.spend(T0, listing), 2_000);
        Spend one = spending.spend(T0 + 1_000, listing);
        Spend two = spending.spend(T0 + 1_000, listing);
        // 2001 spent, 4000 held: a third waits for the answers
        Earliest third = spending.earliest(T0 + 1_000, listing);
        assertTrue(third.answers(), "the answers in flight give back what holds it");
        spending.answered(T0 + 1_100, one, 0);
        spending.answered(T0 + 1_100, two, 0);
        assertFalse(spending.earliest(T0 + 1_100, listing).answers());
    }

    @Test
    void thatTheSourcesWordLowersWhatIsLeftUntilItRenews() {
        Spending spending = of(MINUTE, 6_000);
        spending.spend(T0, Charge.ONE);
        spending.said(T0 + 100, MINUTE, 0L, T0 + 5_000);
        Earliest held = spending.earliest(T0 + 100, Charge.ONE);
        assertEquals(T0 + 5_000, held.at());
        assertEquals(MINUTE, held.by());
        assertEquals(0L, spending.views(T0 + 100).getFirst().sourceLeft());
        // the renewal frees what was spent before it
        assertEquals(T0 + 5_000, spending.earliest(T0 + 5_000, Charge.ONE).at());
        assertEquals(0, spending.views(T0 + 5_000).getFirst().spent());
        assertNull(spending.views(T0 + 5_000).getFirst().sourceLeft());
    }

    @Test
    void thatTheSourcesWordNeverRaisesWhatDcMaySpend() {
        Spending spending = of(MINUTE, 100);
        for (int i = 0; i < 2; i++) {
            spending.spend(T0, new Charge(1, null, false));
        }
        spending.said(T0, MINUTE, 1_000_000L, null);
        Spend spend = spending.spend(T0 + 60_000, new Charge(1, null, false));
        assertEquals(0, spend.reserved());
        // dc's own count of 100 a minute still holds
        assertEquals(100 - 1, spending.views(T0 + 61_000).getFirst().left());
    }

    @Test
    void thatAHoldStopsEveryStartUntilItsTime() {
        Spending spending = of(MINUTE, 6_000);
        spending.hold(T0 + 30_000, T0);
        Earliest earliest = spending.earliest(T0, Charge.ONE);
        assertEquals(T0 + 30_000, earliest.at());
        assertEquals(T0 + 30_000, (long) spending.views(T0).getFirst().holdUntil());
        assertEquals(T0 + 30_000, spending.earliest(T0 + 30_000, Charge.ONE).at());
    }

    // a hold lasts at most the longest window of the host's budgets, and never more than a day; an operator's clear
    // ends it
    @Test
    void thatAHoldIsBoundedByTheLongestWindowAndCleared() {
        Spending spending = of(MINUTE, 6_000);
        spending.hold(Long.MAX_VALUE, T0);
        assertEquals(T0 + 60_000, (long) spending.views(T0).getFirst().holdUntil(), "a minute's window");
        assertTrue(spending.clearHold(T0 + 1));
        assertNull(spending.views(T0 + 1).getFirst().holdUntil());
        assertEquals(T0 + 1, spending.earliest(T0 + 1, Charge.ONE).at(), "the next attempt probes");
        assertFalse(spending.clearHold(T0 + 2), "no hold in force");
        Spending daily = of(new Key(Duration.ofDays(2), false), 6_000);
        daily.hold(Long.MAX_VALUE, T0);
        assertEquals(T0 + Duration.ofDays(1).toMillis(), (long) daily.views(T0).getFirst().holdUntil(), "a day");
        assertEquals(Long.MAX_VALUE, Spending.plus(Long.MAX_VALUE - 1, 5), "saturating");
        assertEquals(Long.MAX_VALUE, Spending.millis(java.time.Instant.MAX));
        assertEquals(Long.MAX_VALUE, Spending.millis(Duration.ofSeconds(Long.MAX_VALUE)));
    }

    @Test
    void thatTwoBudgetsBothHoldAndTheStricterSetsThePace() {
        Spending spending = new Spending();
        spending.rules(Map.of(MINUTE, 1_250L, new Key(Duration.ofHours(24), false), 1_200_000L), T0);
        // a minute's burst is 21, a day's 20000: the minute's burst holds first
        assertEquals(21, startUntil(spending, Charge.ONE, T0, T0 + 1));
    }

    @Test
    void thatABudgetNoRunDeclaresKeepsCountingAndHoldsNothing() {
        Spending spending = of(MINUTE, 100);
        spending.spend(T0, new Charge(50, null, false));
        spending.rules(Map.of(), T0 + 10);
        assertFalse(spending.budgeted());
        spending.spend(T0 + 20, new Charge(40, null, false));
        spending.rules(Map.of(MINUTE, 100L), T0 + 30);
        assertEquals(90, spending.views(T0 + 30).getFirst().spent());
        assertEquals(T0 + 61_000, spending.earliest(T0 + 30, new Charge(20, null, false)).at());
    }

    @Test
    void thatWhatIsKeptIsTakenBack() {
        Spending spending = of(MINUTE, 100);
        spending.spend(T0, new Charge(30, null, false));
        spending.spend(T0 + 5_000, new Charge(20, null, false));
        spending.said(T0 + 5_000, MINUTE, 40L, null);
        Spending again = new Spending();
        again.restore(spending.kept(T0 + 6_000), T0 + 9_000, T0 + 6_000);
        again.rules(Map.of(MINUTE, 100L), T0 + 6_000);
        assertEquals(50, again.views(T0 + 6_000).getFirst().spent());
        assertEquals(40L, again.views(T0 + 6_000).getFirst().sourceLeft());
        assertEquals(T0 + 9_000, again.earliest(T0 + 6_000, Charge.ONE).at());
    }

    // shared: units an answer gives back after its attempt's cost was reported are not given back to the store, and
    // never cancel what is spent later; a report says which units were answered when
    @Test
    void unitsGivenBackAfterAReportNeverCancelWhatIsSpentLater() {
        Spending spending = of(MINUTE, 60);
        spending.share(true);
        Spending.Units first = spending.units(T0);
        spending.allot(first, Map.of(MINUTE, 30L), java.util.List.of(), Map.of(), Long.MIN_VALUE, T0 + 30_000, T0);
        Spend given = spending.spend(T0 + 100, new Charge(3, "line", true));
        Spending.Units reported = spending.units(T0 + 200);
        assertEquals(3, reported.uses().getFirst().spent(), "its cost, in flight");
        assertEquals(0, reported.answeredBy(T0 + 200), "no answer yet");
        spending.allot(reported, Map.of(MINUTE, 30L), java.util.List.of(), Map.of(), Long.MIN_VALUE, T0 + 30_000,
                T0 + 200);
        spending.answered(T0 + 1_500, given, -3);
        assertEquals(0, spending.units(T0 + 2_000).uses().getFirst().spent(), "nothing to take back");
        spending.spend(T0 + 2_500, Charge.ONE);
        Spend answered = spending.spend(T0 + 2_600, new Charge(2, null, false));
        spending.answered(T0 + 3_100, answered, 0);
        Spending.Units later = spending.units(T0 + 4_000);
        assertEquals(3, later.uses().getFirst().spent(), "what was spent since, whole");
        assertEquals(2, later.answeredBy(T0 + 3_999), "the answered attempt, by the end of its second");
        assertEquals(0, later.answeredBy(T0 + 3_998));
    }
}
