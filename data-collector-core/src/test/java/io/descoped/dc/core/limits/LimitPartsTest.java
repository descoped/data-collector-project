package io.descoped.dc.core.limits;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The plain values of the controller and the parts it keeps its state in: the caps, a sample, the latency classes, a
 * block, a decision, the baseline and the sliding count of the retry budget.
 */
class LimitPartsTest {

    static final long MS = 1_000_000L;

    @Test
    void thatCapsCombineToTheStrictest() {
        assertEquals(Integer.MAX_VALUE, Caps.NONE.mostAtOnce());
        assertEquals(0, Caps.NONE.leastSpacingNanos());
        assertEquals(3, new Caps(5, null, null, 3).mostAtOnce());
        assertEquals(5, new Caps(5, null, null, null).mostAtOnce());
        assertEquals(4, new Caps(null, null, null, 4).mostAtOnce());
        assertEquals(500 * MS, new Caps(null, Duration.ofMillis(100), Duration.ofMillis(500), null).leastSpacingNanos());
        assertEquals(100 * MS, new Caps(null, Duration.ofMillis(100), null, null).leastSpacingNanos());
        assertEquals(500 * MS, new Caps(null, null, Duration.ofMillis(500), null).leastSpacingNanos());
    }

    @Test
    void thatCapsAreAtLeastOneAndNotNegative() {
        Duration negative = Duration.ofMillis(-1);
        assertThrows(IllegalArgumentException.class, () -> new Caps(0, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new Caps(null, null, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new Caps(null, negative, null, null));
        assertThrows(IllegalArgumentException.class, () -> new Caps(null, null, negative, null));
        assertEquals(1, new Caps(1, Duration.ZERO, Duration.ZERO, 1).mostAtOnce());
    }

    @Test
    void thatASampleIsWhole() {
        Optional<Duration> none = Optional.empty();
        assertThrows(IllegalArgumentException.class, () -> new Sample(10, 9, Outcome.OK, none, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Sample(10, 10, Outcome.OK, none, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Sample(10, 10, Outcome.OK, none, 1, -1));
        assertEquals(5, new Sample(-5, 0, Outcome.OK, none, 1, 0).latencyNanos(), "times of System.nanoTime()");
    }

    @Test
    void thatALatencyIsClassedAgainstTheBaseline() {
        Defaults.Cuts cuts = Defaults.STANDARD.cuts();
        long ms = 1_000_000L;
        assertEquals(Latency.NORMAL, Latency.of(150 * ms, 100 * ms, cuts));
        assertEquals(Latency.HOLD, Latency.of(151 * ms, 100 * ms, cuts));
        assertEquals(Latency.HOLD, Latency.of(200 * ms, 100 * ms, cuts));
        assertEquals(Latency.CUT, Latency.of(201 * ms, 100 * ms, cuts));
        assertEquals(Latency.NORMAL, Latency.of(10 * ms, ms / 2, cuts), "10 ms over the baseline is noise");
        assertEquals(Latency.CUT, Latency.of(12 * ms, ms, cuts), "more is not");
    }

    @Test
    void thatABlockIsInForceUntilItsTime() {
        Block block = new Block(1, 100, Outcome.BLOCKED);
        assertTrue(block.inForce(99));
        assertFalse(block.inForce(100));
        assertFalse(new Block(2, 100, Outcome.BLOCKED).inForce(200), "a second block lifts too");
        assertFalse(new Block(1, Long.MAX_VALUE - 5, Outcome.BLOCKED).inForce(Long.MIN_VALUE + 5),
                "times compare by their difference, as System.nanoTime() needs: 11 ns after, past the wrap");
    }

    @Test
    void thatADecisionLetsAStartThroughWithoutAPauseOrABlock() {
        Duration spacing = Duration.ZERO;
        assertTrue(new Decision(1, spacing, 10, null, 0).mayStart(10));
        assertFalse(new Decision(1, spacing, 10, null, 0).mayStart(9));
        assertFalse(new Decision(1, spacing, 0, new Block(1, 20, Outcome.REFUSED), 0).mayStart(10));
        assertTrue(new Decision(1, spacing, 0, new Block(1, 20, Outcome.REFUSED), 0).mayStart(20));
    }

    @Test
    void thatTheBaselineIsTheLowestMedianOfItsSpan() {
        long minute = 60_000 * MS;
        Baseline baseline = new Baseline(5 * minute);
        assertEquals(-1, baseline.at(0));
        baseline.add(0, 100);
        baseline.add(minute, 140);
        baseline.add(2 * minute, 120);
        assertEquals(100, baseline.at(4 * minute));
        assertEquals(120, baseline.at(5 * minute), "the 100 is five minutes old");
        assertEquals(120, baseline.last());
        baseline.add(3 * minute, 90);
        assertEquals(90, baseline.at(3 * minute), "a lower median takes over at once");
        assertEquals(-1, baseline.at(8 * minute));
        baseline.add(8 * minute, 70);
        baseline.clear();
        assertEquals(-1, baseline.last());
    }

    @Test
    void thatASlidingCountForgetsWhatLeftItsSpan() {
        long second = 1_000 * MS;
        SlidingCount count = new SlidingCount(120 * second, 120, 0);
        assertEquals(0, count.count(0));
        count.add(0);
        count.add(MS);
        count.add(second);
        assertEquals(3, count.count(second));
        assertEquals(3, count.count(119 * second));
        assertEquals(1, count.count(120 * second), "the first second left the span");
        assertEquals(0, count.count(121 * second));
        count.add(240 * second);
        assertEquals(1, count.count(240 * second), "a slot used again starts from 0");
        SlidingCount early = new SlidingCount(120 * second, 120, 0);
        early.add(-second);
        assertEquals(1, early.count(0), "a time before the origin counts");
    }

    @Test
    void thatDefaultsAreCheckedWhenMade() {
        Defaults d = Defaults.STANDARD;
        Duration zero = Duration.ZERO;
        Duration second = Duration.ofSeconds(1);
        Defaults.Windows windows = d.windows();
        Defaults.Cuts cuts = d.cuts();
        Defaults.Blocks blocks = d.blocks();
        Defaults.Baselines baselines = d.baselines();
        Defaults.Retries retries = d.retries();
        assertThrows(IllegalArgumentException.class,
                () -> new Defaults(null, cuts, blocks, baselines, retries, 0.1));
        assertThrows(IllegalArgumentException.class,
                () -> new Defaults(windows, cuts, blocks, baselines, retries, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new Defaults(windows, cuts, blocks, baselines, retries, -0.1));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Windows(0, 50, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Windows(5, 4, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Windows(5, 50, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Windows(5, 50, null));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Cuts(1, 2, 0.9, 0.7, 0.5, second, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Cuts(1.5, 1.4, 0.9, 0.7, 0.5, second, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Cuts(1.5, 2, 1, 0.7, 0.5, second, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Cuts(1.5, 2, 0.9, 0, 0.5, second, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Cuts(1.5, 2, 0.9, 0.7, -0.5, second, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Cuts(1.5, 2, 0.9, 0.7, 0.5, zero, zero));
        Duration negative = Duration.ofMillis(-1);
        assertThrows(IllegalArgumentException.class,
                () -> new Defaults.Cuts(1.5, 2, 0.9, 0.7, 0.5, second, negative));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Blocks(0, second, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Blocks(3, zero, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Blocks(3, second, zero));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Baselines(zero, second, 2));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Baselines(second, zero, 2));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Baselines(second, second, 0));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Retries(-0.1, 3, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Retries(1.1, 3, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Retries(0.1, -1, second));
        assertThrows(IllegalArgumentException.class, () -> new Defaults.Retries(0.1, 3, zero));
        assertEquals(0, new Defaults.Retries(0, 0, second).extra(), "no retries at all is a budget too");
    }
}
