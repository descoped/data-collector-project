package io.descoped.dc.core.limits;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The rules of the controller, one test each, on a virtual clock and a seeded random: every answer comes 1 ms after the
 * one before it, so a window ends by its answers unless a test lets time pass.
 */
class ControllerTest {

    static final long MS = 1_000_000L;
    static final long S = 1_000 * MS;
    static final Defaults D = Defaults.STANDARD;

    long now;
    Controller c;

    Controller probing(Caps caps) {
        c = Controller.probing(caps, D, new Random(1), now);
        return c;
    }

    Controller declared(int atOnce) {
        c = Controller.declared(new Caps(atOnce, null, null, null), D, new Random(1), now);
        return c;
    }

    Controller startingAt(int start) {
        c = Controller.startingAt(start, Caps.NONE, D, new Random(1), now);
        return c;
    }

    Decision answer(Outcome outcome, long latencyMs, int inFlight, long generation, Duration retryAfter) {
        now += MS;
        return c.onSample(now, new Sample(now - latencyMs * MS, now, outcome, Optional.ofNullable(retryAfter),
                inFlight, generation));
    }

    Decision answer(Outcome outcome, long generation) {
        return answer(outcome, 100, 1, generation, null);
    }

    Decision ok(long latencyMs, int inFlight) {
        return answer(Outcome.OK, latencyMs, inFlight, c.generation(), null);
    }

    // the answers of one whole window, which starts now
    Decision window(long latencyMs, int inFlight) {
        int size = Math.clamp(c.limit(), D.windows().least(), D.windows().most());
        Decision decision = null;
        for (int i = 0; i < size; i++) {
            decision = ok(latencyMs, inFlight);
        }
        return decision;
    }

    // the answers that measure the baseline again, sent with one in flight
    void measure(long latencyMs) {
        assertTrue(c.remeasuring());
        for (int i = 0; i < D.windows().least(); i++) {
            ok(latencyMs, 1);
        }
        assertFalse(c.remeasuring());
    }

    Decision idle(long after) {
        now += after;
        return c.onIdle(now);
    }

    @Test
    void thatSlowStartDoublesTheLimitEachCleanWindow() {
        probing(Caps.NONE);
        assertEquals(1, c.limit());
        assertEquals(2, window(100, 1).limit());
        assertEquals(4, window(100, 1).limit());
        assertEquals(8, window(100, 2).limit());
        assertEquals(16, window(100, 4).limit());
        assertEquals(Controller.Phase.SLOW_START, c.phase());
    }

    // what each window saw and decided is kept for the events, once, oldest first: a window a cut ends early is not
    // one; taking them changes no decision
    @Test
    void thatEachWindowThatEndsIsKeptWithWhatItSaw() {
        probing(Caps.NONE);
        assertEquals(List.of(), c.windowsEnded());
        Decision ending = window(100, 1);
        List<Controller.WindowEnded> first = c.windowsEnded();
        assertEquals(1, first.size());
        Controller.WindowEnded one = first.getFirst();
        assertEquals(1, one.limit());
        assertEquals(2, one.next(), "slow start doubles");
        assertEquals(5, one.answers());
        assertEquals(1, one.inUse());
        assertEquals(100 * MS, one.p50Nanos());
        assertEquals(100 * MS, one.p90Nanos());
        assertEquals(-1, one.baselineNanos(), "no baseline before the first window");
        assertEquals(Latency.NORMAL, one.latency());
        assertFalse(one.measuring());
        assertEquals(ending.spacing().toNanos(), one.spacingNanos(), "the spacing of the decision it ended with");
        assertEquals(List.of(), c.windowsEnded(), "taken once");

        window(100, 1);
        window(250, 4);
        List<Controller.WindowEnded> two = c.windowsEnded();
        assertEquals(2, two.size());
        assertEquals(2, two.get(0).limit());
        assertEquals(100 * MS, two.get(0).baselineNanos());
        Controller.WindowEnded slow = two.get(1);
        assertEquals(Latency.CUT, slow.latency(), "p90 250 ms over 2 x 100 ms");
        assertEquals(4, slow.limit());
        assertEquals(3, slow.next(), "4 x 0.9, rounded down");

        answer(Outcome.BUSY, c.generation());
        assertEquals(List.of(), c.windowsEnded(), "a cut ends its window early, and it is not one");
    }

    // the spacing a window keeps is that of the decision made when it ended, not of a later one: a window that ends
    // by its time keeps the spacing of that idle decision, whatever answers come after it is taken
    @Test
    void thatAWindowKeepsTheSpacingDecidedWhenItEnded() {
        probing(Caps.NONE);
        window(100, 1);
        window(100, 2);
        c.windowsEnded();
        ok(100, 1);
        Decision ended = idle(D.windows().longest().toNanos());
        for (int i = 0; i < 3; i++) {
            ok(20, 1);
        }
        List<Controller.WindowEnded> windows = c.windowsEnded();
        assertEquals(1, windows.size());
        assertEquals(ended.spacing().toNanos(), windows.getFirst().spacingNanos());
        assertEquals((double) (100 * MS / 4), (double) ended.spacing().toNanos(), (double) (100 * MS / 4 / 10 + 1),
                "the median of the window over L, within the jitter");
        assertNotEquals(windows.getFirst().spacingNanos(), c.onIdle(now).spacing().toNanos(),
                "a later decision draws another jitter");
    }

    @Test
    void thatTheWindowsKeptAreBounded() {
        startingAt(1);
        for (int i = 0; i < 40; i++) {
            window(100, 1);
        }
        assertEquals(16, c.windowsEnded().size(), "the last ones only, when none is taken");
    }

    @Test
    void thatSlowStartStopsAtTheFirstBadSignal() {
        probing(Caps.NONE);
        window(100, 1);
        window(100, 1);
        window(100, 2);
        assertEquals(8, c.limit());
        assertEquals(5, answer(Outcome.BUSY, c.generation()).limit(), "8 x 0.7, rounded down");
        assertEquals(Controller.Phase.AVOIDANCE, c.phase());
        assertEquals(5, c.ssthresh());
        assertEquals(6, window(100, 3).limit(), "then one more per clean window");
    }

    @Test
    void thatSlowStartStopsAtTheCeiling() {
        probing(new Caps(6, null, null, null));
        window(100, 1);
        window(100, 1);
        assertEquals(6, window(100, 2).limit(), "4 doubled is 8, over the ceiling");
        assertEquals(Controller.Phase.AVOIDANCE, c.phase());
        assertEquals(6, window(100, 6).limit());
    }

    @Test
    void thatALatencyHoldEndsSlowStartWithoutACut() {
        probing(Caps.NONE);
        window(100, 1);
        window(100, 1);
        assertEquals(4, c.limit());
        for (int i = 0; i < 3; i++) {
            ok(100, 4);
        }
        ok(160, 4);
        Decision held = ok(160, 4);
        assertEquals(4, held.limit(), "p90 160 ms over 1.5 x 100 ms holds");
        assertEquals(0, held.generation());
        assertEquals(Controller.Phase.AVOIDANCE, c.phase());
        assertEquals(4, c.ssthresh());
    }

    @Test
    void thatTheLimitGrowsByOnePerCleanWindow() {
        declared(10);
        assertEquals(7, answer(Outcome.BUSY, 0).limit());
        assertEquals(8, window(100, 4).limit());
        assertEquals(9, window(100, 4).limit());
        assertEquals(10, window(100, 5).limit());
        assertEquals(10, window(100, 5).limit(), "never over what the source declares");
    }

    @Test
    void thatAnUnusedLimitDoesNotGrow() {
        probing(Caps.NONE);
        window(100, 1);
        window(100, 1);
        assertEquals(4, window(100, 1).limit(), "1 in flight of 4: under half");
        assertEquals(8, window(100, 2).limit(), "2 of 4: half");
    }

    @Test
    void thatAWindowCutsOnceHoweverManyAnswersAreBad() {
        startingAt(10);
        assertEquals(7, answer(Outcome.BUSY, 0).limit());
        for (int i = 0; i < 9; i++) {
            Decision decision = answer(Outcome.BUSY, 0);
            assertEquals(7, decision.limit());
            assertEquals(1, decision.generation());
        }
    }

    @Test
    void thatAnAnswerSentBeforeTheLastCutDoesNotCut() {
        startingAt(10);
        answer(Outcome.BUSY, 0);
        assertEquals(4, answer(Outcome.BUSY, 1).limit(), "a new window: 7 x 0.7");
        assertEquals(2, c.generation());
        assertEquals(4, answer(Outcome.BUSY, 0).limit(), "sent two cuts ago");
        Decision told = answer(Outcome.BUSY_TOLD, 0, 1, 0, Duration.ofSeconds(1));
        assertEquals(4, told.limit(), "not of the generation that cut: no stronger cut");
        assertFalse(told.mayStart(now), "but its Retry-After holds");
        assertEquals(2, told.generation());
    }

    @Test
    void thatTheStrongestAnswerOfTheWindowDecidesItsCut() {
        startingAt(10);
        assertEquals(7, answer(Outcome.BUSY, 0).limit());
        Decision stronger = answer(Outcome.BUSY_TOLD, 0);
        assertEquals(5, stronger.limit(), "10 x 0.5, the one cut made stronger");
        assertEquals(1, stronger.generation(), "not a second cut");
        assertEquals(5, c.ssthresh());
        assertEquals(5, answer(Outcome.BUSY, 0).limit(), "a weaker one changes nothing");
    }

    @Test
    void thatALaterWindowStrengthensItsCutFromTheLimitItCut() {
        startingAt(10);
        answer(Outcome.BUSY, 0);
        window(100, 7);
        assertEquals(8, c.limit());
        assertEquals(5, answer(Outcome.BUSY_TOLD, 0).limit(), "from the 10 it cut, under the 8 it grew to");
    }

    @Test
    void thatRetryAfterPausesTheHostAndHalvesTheLimit() {
        startingAt(10);
        Decision told = answer(Outcome.BUSY_TOLD, 50, 5, 0, Duration.ofSeconds(30));
        long until = now + 30 * S;
        assertEquals(5, told.limit());
        assertEquals(until, told.pauseUntilNanos());
        assertFalse(told.mayStart(now));
        Decision before = idle(30 * S - 1);
        assertFalse(before.mayStart(now));
        assertEquals(until, before.pauseUntilNanos());
        Decision after = idle(1);
        assertTrue(after.mayStart(now));
        assertEquals(now, after.pauseUntilNanos());
    }

    @Test
    void thatAPauseIsBoundedAndOnlyEverLengthened() {
        startingAt(10);
        Decision told = answer(Outcome.BUSY_TOLD, 50, 5, 0, Duration.ofHours(1));
        long until = now + D.cuts().retryAfterMax().toNanos();
        assertEquals(until, told.pauseUntilNanos(), "bounded by retry-after.max");
        assertEquals(until, answer(Outcome.BUSY_TOLD, 50, 5, 0, Duration.ofSeconds(10)).pauseUntilNanos());
        startingAt(10);
        answer(Outcome.BUSY_TOLD, 50, 5, 0, Duration.ofSeconds(10));
        Decision longer = answer(Outcome.BUSY_TOLD, 50, 5, 0, Duration.ofSeconds(60));
        assertEquals(now + 60 * S, longer.pauseUntilNanos());
    }

    @Test
    void thatBusyToldWithoutRetryAfterOnlyHalves() {
        startingAt(10);
        Decision told = answer(Outcome.BUSY_TOLD, 0);
        assertEquals(5, told.limit());
        assertTrue(told.mayStart(now));
    }

    @Test
    void thatBusyCutsTheLimitBySevenTenthsToAtLeastOne() {
        startingAt(10);
        assertEquals(7, answer(Outcome.BUSY, 0).limit());
        startingAt(1);
        Decision decision = answer(Outcome.BUSY, 0);
        assertEquals(1, decision.limit());
        assertEquals(1, decision.generation(), "still the window's one cut");
    }

    @Test
    void thatOtherAnswersDoNothing() {
        startingAt(10);
        Decision decision = null;
        for (int i = 0; i < 100; i++) {
            decision = answer(Outcome.OTHER, 0);
        }
        assertEquals(10, decision.limit());
        assertEquals(0, decision.generation());
        assertEquals(-1, c.baselineNanos());
    }

    @Test
    void thatAWindowSlowerThanTheBaselineHoldsAndThenCuts() {
        startingAt(10);
        answer(Outcome.BUSY, 0);
        assertEquals(8, window(100, 7).limit());
        assertEquals(100 * MS, c.baselineNanos());
        for (int i = 0; i < 7; i++) {
            ok(100, 8);
        }
        assertEquals(8, ok(160, 8).limit(), "p90 over 1.5 x the baseline holds");
        for (int i = 0; i < 7; i++) {
            ok(100, 8);
        }
        Decision cut = ok(250, 8);
        assertEquals(7, cut.limit(), "p90 over 2 x the baseline cuts by 0.9");
        assertEquals(2, cut.generation());
    }

    @Test
    void thatAWindowEndsAfterItsLongestTime() {
        probing(Caps.NONE);
        ok(100, 1);
        ok(100, 1);
        assertEquals(1, idle(D.windows().longest().toNanos() - 3 * MS).limit());
        assertEquals(2, idle(MS).limit(), "two answers in ten seconds are a window");
        assertEquals(2, idle(D.windows().longest().toNanos()).limit(), "an empty window grows nothing");
    }

    @Test
    void thatTheBaselineFollowsAHostThatGotSlowerForGood() {
        probing(Caps.NONE);
        window(100, 1);
        window(100, 1);
        window(100, 2);
        window(100, 4);
        assertEquals(16, c.limit());
        assertEquals(14, window(300, 16).limit(), "300 ms is three times the baseline: cut by 0.9");
        assertEquals(12, window(300, 14).limit(), "each window");
        assertEquals(100 * MS, c.baselineNanos());

        Decision measuring = idle(D.baselines().remeasureAfter().toNanos());
        assertTrue(c.remeasuring(), "not refreshed for a minute");
        assertEquals(2, measuring.limit(), "measured again at 2 at once");
        assertTrue(c.toString().contains("measuring the baseline again"));
        assertEquals(2, ok(300, 5).limit(), "an answer sent with 5 in flight measures the queue, not the host");
        for (int i = 0; i < D.windows().least(); i++) {
            ok(300, 2);
        }
        assertFalse(c.remeasuring());
        assertEquals(300 * MS, c.baselineNanos());
        assertEquals(12, c.limit(), "the limit back");
        assertEquals(12, window(300, 12).limit(), "the climb back to it does not grow");
        assertEquals(13, window(300, 12).limit(), "300 ms is the host now: the window is clean");
    }

    @Test
    void thatTheEndOfAMeasureKeepsTheRefusalsOfItsWindow() {
        startingAt(10);
        window(100, 10);
        idle(D.baselines().remeasureAfter().toNanos());
        assertNull(answer(Outcome.REFUSED, c.generation()).block());
        assertNull(answer(Outcome.REFUSED, c.generation()).block());
        measure(100);
        Decision third = answer(Outcome.REFUSED, c.generation());
        assertNotNull(third.block(), "three refusals in one window, a measure ending between them");
        assertEquals(Outcome.REFUSED, third.block().why());
    }

    @Test
    void thatAWindowAsQuickAsTheBaselineEndsItsMeasure() {
        c = Controller.startingAt(10, new Caps(10, null, null, null), D, new Random(1), now);
        window(100, 10);
        idle(D.baselines().remeasureAfter().toNanos());
        assertTrue(c.remeasuring());
        assertEquals(10, window(100, 10).limit());
        assertFalse(c.remeasuring(), "refreshed by the window");
    }

    @Test
    void thatABlockStopsTheHostUntilItsCoolDownAndCapsItForTheRun() {
        probing(Caps.NONE);
        window(100, 1);
        window(100, 1);
        window(100, 2);
        assertEquals(8, c.limit());
        Decision blocked = answer(Outcome.BLOCKED, c.generation());
        long until = now + D.blocks().coolDown().toNanos();
        assertEquals(new Block(1, until, Outcome.BLOCKED), blocked.block());
        assertEquals(1, blocked.limit());
        assertEquals(4, c.ceiling(), "half the 8 at the block");
        assertFalse(blocked.mayStart(now));
        assertFalse(c.mayRetry(now), "no retry while blocked");
        assertTrue(c.toString().contains("block Block[count=1"));

        Decision before = idle(until - now - 1);
        assertNotNull(before.block());
        assertFalse(before.mayStart(now));
        Decision after = idle(1);
        assertNull(after.block());
        assertTrue(after.mayStart(now));
        assertEquals(1, after.limit(), "probed with 1");
        assertEquals(Controller.Phase.SLOW_START, c.phase());
        measure(100);
        assertEquals(1, window(100, 1).limit(), "the climb after a measure does not grow");
        assertEquals(2, window(100, 1).limit());
        assertEquals(4, window(100, 1).limit());
        assertEquals(4, window(100, 4).limit(), "never over the ceiling again");
    }

    @Test
    void thatAnAnswerSentBeforeTheBlockIsNotABlockAgain() {
        startingAt(8);
        ok(100, 1);
        answer(Outcome.BLOCKED, 0);
        for (int i = 0; i < 3; i++) {
            answer(Outcome.BLOCKED, 0);
            answer(Outcome.REFUSED, 0);
        }
        assertEquals(1, c.blocks());
        assertFalse(c.onSample(now, new Sample(now, now, Outcome.OK, Optional.empty(), 1, 0)).mayStart(now));
    }

    @Test
    void thatEveryBlockLiftsAfterItsCoolDown() {
        startingAt(8);
        ok(100, 1);
        answer(Outcome.BLOCKED, 0);
        idle(D.blocks().coolDown().toNanos());
        measure(100);
        window(100, 1);
        assertEquals(2, window(100, 1).limit());
        Decision second = answer(Outcome.BLOCKED, c.generation());
        assertEquals(2, second.block().count());
        assertEquals(1, c.ceiling());
        Decision before = idle(D.blocks().coolDown().toNanos() - 1);
        assertNotNull(before.block());
        assertFalse(c.mayRetry(now));
        Decision after = idle(1);
        assertNull(after.block(), "the second block lifts too: how many end a run's work is the gate's to count");
        assertTrue(after.mayStart(now));
        assertEquals(1, after.limit(), "under the ceiling of the blocks");
    }

    @Test
    void thatThreeRefusalsInAWindowOfAHostThatAnsweredAreABlock() {
        probing(Caps.NONE);
        window(100, 1);
        assertNull(answer(Outcome.REFUSED, 0).block());
        assertNull(answer(Outcome.REFUSED, 0).block());
        Decision blocked = answer(Outcome.REFUSED, 0);
        assertEquals(Outcome.REFUSED, blocked.block().why());
    }

    @Test
    void thatRefusalsOfAnAttemptSentBeforeACutStillCount() {
        startingAt(10);
        ok(100, 1);
        answer(Outcome.BUSY, 0);
        answer(Outcome.REFUSED, 0);
        answer(Outcome.REFUSED, 0);
        assertEquals(1, answer(Outcome.REFUSED, 0).block().count());
    }

    @Test
    void thatRefusalsOfAHostThatNeverAnsweredAreTheRequestsFault() {
        startingAt(10);
        Decision decision = null;
        for (int i = 0; i < 10; i++) {
            decision = answer(Outcome.REFUSED, 0);
        }
        assertNull(decision.block());
        assertEquals(10, decision.limit());
    }

    @Test
    void thatARefusalMakesItsWindowNotClean() {
        probing(Caps.NONE);
        window(100, 1);
        for (int i = 0; i < 4; i++) {
            ok(100, 2);
        }
        assertEquals(2, answer(Outcome.REFUSED, 0).limit(), "no growth");
        assertEquals(Controller.Phase.AVOIDANCE, c.phase(), "the end of slow start");
    }

    @Test
    void thatTheDeclaredLimitIsNeverPassed() {
        declared(4);
        for (int i = 0; i < 20; i++) {
            assertEquals(4, window(100, 4).limit());
        }
    }

    @Test
    void thatTheSpacingIsNeverUnderTheCaps() {
        probing(new Caps(null, Duration.ofMillis(100), null, null));
        window(20, 1);
        for (int i = 0; i < 1000; i++) {
            long spacing = c.onIdle(now).spacing().toNanos();
            assertTrue(spacing >= 100 * MS && spacing <= 110 * MS, "the declared spacing, spread up only: " + spacing);
        }
        probing(new Caps(null, Duration.ofMillis(100), Duration.ofSeconds(1), null));
        for (int i = 0; i < 1000; i++) {
            assertTrue(c.onIdle(now).spacing().toNanos() >= S, "the crawl-delay, the longer");
        }
    }

    @Test
    void thatTheRememberedCeilingIsNeverPassed() {
        probing(new Caps(null, null, null, 3));
        window(100, 1);
        window(100, 1);
        assertEquals(3, c.limit());
        assertEquals(3, window(100, 3).limit());
    }

    @Test
    void thatNewCapsClampTheLimitAtOnce() {
        declared(10);
        assertEquals(3, c.onCaps(now, new Caps(3, null, null, null)).limit());
        assertEquals(3, c.onCaps(now, new Caps(6, null, null, null)).limit(), "higher caps do not raise it");
        window(100, 3);
        window(100, 3);
        window(100, 3);
        assertEquals(6, window(100, 3).limit(), "it grows to them");
    }

    @Test
    void thatTheStartingPointsDiffer() {
        probing(Caps.NONE);
        assertEquals(1, c.limit());
        assertEquals(Controller.Phase.SLOW_START, c.phase());
        assertEquals(Integer.MAX_VALUE, c.ceiling());

        declared(6);
        assertEquals(6, c.limit());
        assertEquals(Controller.Phase.AVOIDANCE, c.phase());
        assertEquals(4, answer(Outcome.BUSY, 0).limit());
        window(100, 4);
        window(100, 4);
        assertEquals(6, window(100, 4).limit(), "recovers to what it declares");
        assertEquals(6, window(100, 6).limit(), "and no more");

        startingAt(8);
        assertEquals(8, c.limit());
        assertEquals(Integer.MAX_VALUE, c.ceiling(), "its start is no ceiling");
        assertEquals(9, window(100, 8).limit(), "it grows when it is used: the caps bound it, not its start");
        assertEquals(6, answer(Outcome.BUSY, c.generation()).limit(), "cut on the first bad signal");

        c = Controller.startingAt(8, new Caps(8, null, null, null), D, new Random(1), now);
        assertEquals(8, window(100, 8).limit(), "the caps the runs give bound it");
    }

    @Test
    void thatAStartingPointNeedsANumber() {
        Random random = new Random(1);
        assertThrows(IllegalArgumentException.class, () -> Controller.declared(Caps.NONE, D, random, 0));
        assertThrows(IllegalArgumentException.class, () -> Controller.startingAt(0, Caps.NONE, D, random, 0));
    }

    @Test
    void thatTheRetryBudgetIsATenthOfTheAnswersPlusThree() {
        probing(Caps.NONE);
        for (int i = 0; i < 3; i++) {
            assertTrue(c.mayRetry(now));
            c.onRetry(now);
        }
        assertFalse(c.mayRetry(now), "3 with no answers");
        for (int i = 0; i < 100; i++) {
            answer(Outcome.OTHER, 0);
        }
        for (int i = 0; i < 10; i++) {
            assertTrue(c.mayRetry(now));
            c.onRetry(now);
        }
        assertFalse(c.mayRetry(now), "10 % of 100, plus 3");
        now += D.retries().span().toNanos();
        assertTrue(c.mayRetry(now), "two minutes later, forgotten");
        c.onRetry(now);
        c.onRetry(now);
        c.onRetry(now);
        assertFalse(c.mayRetry(now));
    }

    @Test
    void thatTheRetryAllowanceIsThePlacesOfTheRunsWhenMore() {
        probing(Caps.NONE);
        c.onRetryAllowance(5);
        for (int i = 0; i < 5; i++) {
            assertTrue(c.mayRetry(now));
            c.onRetry(now);
        }
        assertFalse(c.mayRetry(now), "5 places with no answers");
        c.onRetryAllowance(2);
        assertFalse(c.mayRetry(now), "a run left: the budget's own 3 holds, and 5 are spent");
        now += D.retries().span().toNanos();
        for (int i = 0; i < 3; i++) {
            assertTrue(c.mayRetry(now));
            c.onRetry(now);
        }
        assertFalse(c.mayRetry(now), "3, the budget's own, when the places are fewer");
    }

    @Test
    void thatStartWithStartsInSlowStartAndLearnsUpToTheCaps() {
        c = Controller.startingWith(2, new Caps(6, null, null, null), D, new Random(1), now);
        assertEquals(2, c.limit());
        assertEquals(Controller.Phase.SLOW_START, c.phase());
        assertEquals(4, window(100, 2).limit());
        assertEquals(6, window(100, 2).limit(), "8 is over the cap");
        Random random = new Random(1);
        assertThrows(IllegalArgumentException.class, () -> Controller.startingWith(0, Caps.NONE, D, random, 0));
    }

    @Test
    void thatClearingABlockProbesTheHostAsItsCoolDownWould() {
        startingAt(8);
        ok(100, 1);
        assertFalse(c.onClear(now).cleared(), "no block to clear");
        Decision blocked = answer(Outcome.BLOCKED, 0);
        assertFalse(blocked.mayStart(now));
        Controller.Cleared cleared = c.onClear(now);
        assertTrue(cleared.cleared());
        assertNull(cleared.decision().block());
        assertTrue(cleared.decision().mayStart(now));
        assertEquals(1, cleared.decision().limit(), "probed with 1");
        assertEquals(1, c.blocks(), "the block is counted");
        assertTrue(c.mayRetry(now));
        assertFalse(c.onClear(now).cleared(), "cleared once");
    }

    @Test
    void thatARetryMayFollowABlockOnceItsCoolDownEnded() {
        startingAt(4);
        ok(100, 1);
        Decision blocked = answer(Outcome.BLOCKED, 0);
        assertFalse(c.mayRetry(now));
        assertTrue(c.mayRetry(blocked.block().untilNanos()), "a block whose time has come is not in force");
    }

    @Test
    void thatTheSpacingIsTheLatencyOverTheLimitWithinTenPercent() {
        probing(Caps.NONE);
        window(100, 1);
        assertEquals(2, c.limit());
        long least = Long.MAX_VALUE;
        long most = 0;
        for (int i = 0; i < 1000; i++) {
            long spacing = c.onIdle(now).spacing().toNanos();
            least = Math.min(least, spacing);
            most = Math.max(most, spacing);
        }
        assertTrue(least >= 45 * MS && least < 50 * MS, "100 ms / 2, 10 % under at most: " + least);
        assertTrue(most > 50 * MS && most <= 55 * MS, "10 % over at most: " + most);
    }

    // a request that runs under another attempt's place (a page's script) is told by its outcome alone: its quick
    // answers enter no window and no baseline, so the pages after them, as slow as before, are not cut; its 429 still
    // pauses the host and cuts
    @Test
    void thatAnAnswerNotTimedCountsItsOutcomeButNotItsLatency() {
        declared(4);
        window(400, 4);
        window(400, 4);
        long baseline = c.baselineNanos();
        assertEquals(400 * MS, baseline);
        for (int i = 0; i < 200; i++) {
            now += MS;
            c.onSample(now, new Sample(now - 2 * MS, now, Outcome.OK, Optional.empty(), 4, c.generation(), false));
        }
        assertEquals(baseline, c.baselineNanos(), "a script's latency is no measure of the host");
        assertEquals(List.of(400 * MS, 400 * MS), c.windowsEnded().stream().map(Controller.WindowEnded::p50Nanos)
                .toList(), "and its answers end no window");
        window(400, 4);
        window(400, 4);
        assertEquals(4, c.limit(), "the pages, as slow as before, are not cut");

        now += MS;
        Decision told = c.onSample(now, new Sample(now - MS, now, Outcome.BUSY_TOLD,
                Optional.of(Duration.ofSeconds(5)), 4, c.generation(), false));
        assertTrue(told.pauseUntilNanos() - now >= 4 * S, "its Retry-After pauses the host");
        assertTrue(c.limit() < 4, "and it cuts");
    }

    @Test
    void thatASampleOfAGenerationNotGivenIsRefused() {
        startingAt(4);
        Sample future = new Sample(now, now, Outcome.OK, Optional.empty(), 1, 1);
        assertThrows(IllegalArgumentException.class, () -> c.onSample(now, future));
    }

    @Test
    void thatTheStateIsPlainNumbers() {
        probing(Caps.NONE);
        assertEquals("limit 1, ssthresh none, SLOW_START, ceiling none, generation 0, window 0 of 5, baseline -1 ns,"
                + " median 0 ns, pause until 0, blocks 0, block none", c.toString());
        startingAt(8);
        assertTrue(c.toString().startsWith("limit 8, ssthresh 8, AVOIDANCE, ceiling none"));
    }
}
