package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.Lease;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.SplittableRandom;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The units of a host's budgets shared by instances of dc, on plain values (Allotments is pure): a grant is a fair part
 * of what is left, at most the mean rate for two lease periods and a burst; what an instance spent is counted at its
 * renewal; an allotment whose lease ended counts as spent, once; the source's word raises the count or frees what was
 * counted before its renewal; a hold reaches every instance; and in every renewal the count and the live allotments
 * never pass the budget.
 */
class AllotmentsTest {

    static final Instant T0 = Instant.parse("2026-12-10T10:00:00Z");
    static final Duration PERIOD = Duration.ofSeconds(10);
    static final Spending.Key HOUR = new Spending.Key(Duration.ofHours(1), true);
    static final Spending.Key ROLLING = new Spending.Key(Duration.ofHours(1), false);
    static final long NONE = Long.MIN_VALUE;

    static Allotments.Report report(String instance, Spending.Key key, long units, long spent, long granted,
                                    Long wants) {
        return report(instance, new Spending.Use(key, units, spent, granted, wants, 0, null, NONE), NONE);
    }

    static Allotments.Report report(String instance, Spending.Use use, long holdUntil) {
        return report(instance, use, holdUntil, new TreeMap<>());
    }

    static Allotments.Report report(String instance, Spending.Use use, long holdUntil,
                                    NavigableMap<Long, Long> answered) {
        return new Allotments.Report(instance, new Spending.Units(List.of(use), 0, holdUntil, answered));
    }

    // what the source said is left at a time, read by an instance whose last renewal counted nothing
    static Spending.Word said(Spending.Key key, long left, Instant at) {
        return new Spending.Word(left, at.toEpochMilli(), at.plus(key.window()).toEpochMilli(),
                new UnitWindow(key.window(), key.fixed()).buckets(at.toEpochMilli()));
    }

    // units answered at a time, as a report holds them
    static NavigableMap<Long, Long> answered(Instant at, long units) {
        return new TreeMap<>(Map.of(at.toEpochMilli(), units));
    }

    static long granted(Allotments.Renewed renewed, Spending.Key key) {
        return renewed.granted().getOrDefault(key, 0L);
    }

    static long counted(Allotments.Renewed renewed, Spending.Key key, Instant at) {
        UnitWindow window = new UnitWindow(key.window(), key.fixed());
        renewed.counted().stream().filter(kept -> kept.key().equals(key))
                .forEach(kept -> window.restore(kept.buckets()));
        return window.spent(at.toEpochMilli());
    }

    // 3600 an hour: the mean rate for two periods of ten seconds is 20, the burst 60
    @Test
    void theFirstGrantIsTheMeanRateForTwoPeriodsAndABurst() {
        Allotments.Renewed first = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        assertEquals(80, granted(first, HOUR));
        Lease lease = first.budget().lease("one").orElseThrow();
        assertEquals(List.of(new Allotment(Duration.ofHours(1), true, 80, 0, null, null, 0)), lease.allotments());
        assertEquals(T0.plus(PERIOD.multipliedBy(3)), lease.expires());
        assertEquals(T0.plus(PERIOD.multipliedBy(3)).toEpochMilli(), first.until());
        assertEquals(List.of(), first.budget().state().spent(), "nothing spent yet");
        assertEquals(1, first.budget().state().limit(), "the units key learns nothing of the host");
    }

    // a second instance gets nothing while the first holds the whole; as the first renews it is granted its fair part,
    // and the second then the rest
    @Test
    void twoInstancesTakeTurnsToFairParts() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        assertEquals(0, granted(two, HOUR), "the first holds the whole");
        one = Allotments.renew(two.budget(), report("one", HOUR, 3600, 80, 80, null), T0.plusSeconds(10), PERIOD);
        assertEquals(40, granted(one, HOUR), "its fair part");
        assertEquals(80, counted(one, HOUR, T0.plusSeconds(10)), "what it spent is counted");
        two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null), T0.plusSeconds(11), PERIOD);
        assertEquals(40, granted(two, HOUR));
    }

    // an instance that spent less than it was granted wants what it spent; the other takes the rest
    @Test
    void anInstanceWantsWhatItSpent() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        one = Allotments.renew(one.budget(), report("one", HOUR, 3600, 5, 80, 5L), T0.plusSeconds(10), PERIOD);
        assertEquals(80, granted(one, HOUR), "alone, it is granted the whole");
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null),
                T0.plusSeconds(11), PERIOD);
        assertEquals(0, granted(two, HOUR), "until the first gives some up");
        one = Allotments.renew(two.budget(), report("one", HOUR, 3600, 5, 80, 5L), T0.plusSeconds(20), PERIOD);
        assertEquals(5, granted(one, HOUR), "it wants what it spent");
        two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null), T0.plusSeconds(21), PERIOD);
        assertEquals(75, granted(two, HOUR));
    }

    // a crashed instance's allotment counts as spent once its lease ended, once; when it comes back, only what it spent
    // past that allotment is new
    @Test
    void theAllotmentOfALeaseThatEndedCountsAsSpentOnce() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Instant ended = T0.plusSeconds(31);
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null), ended, PERIOD);
        assertEquals(80, counted(two, HOUR, ended), "the whole allotment");
        assertTrue(two.budget().lease("one").isEmpty(), "and the lease dropped");
        assertEquals(80, granted(two, HOUR));
        two = Allotments.renew(two.budget(), report("two", HOUR, 3600, 0, 80, 0L), ended.plusSeconds(1), PERIOD);
        assertEquals(80, counted(two, HOUR, ended), "counted once");
        Allotments.Renewed back = Allotments.renew(two.budget(), report("one", HOUR, 3600, 90, 80, null),
                ended.plusSeconds(2), PERIOD);
        assertEquals(90, counted(back, HOUR, ended), "what it spent past its allotment");
    }

    // an instance whose own lease ended but is still kept reports what it spent, exactly
    @Test
    void anInstanceWhoseOwnLeaseEndedReportsWhatItSpent() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Allotments.Renewed late = Allotments.renew(one.budget(), report("one", HOUR, 3600, 30, 80, null),
                T0.plusSeconds(40), PERIOD);
        assertEquals(30, counted(late, HOUR, T0.plusSeconds(40)));
    }

    // what the source says is left raises the count to the budget less it
    @Test
    void theSourcesLeftRaisesTheCount() {
        Spending.Use said = new Spending.Use(HOUR, 3600, 0, 0, null, 0, said(HOUR, 10, T0), NONE);
        Allotments.Renewed renewed = Allotments.renew(Budget.EMPTY, report("one", said, NONE), T0, PERIOD);
        assertEquals(3590, counted(renewed, HOUR, T0));
        assertEquals(10, granted(renewed, HOUR));
        renewed = Allotments.renew(renewed.budget(), report("one", said, NONE), T0.plusSeconds(1), PERIOD);
        assertEquals(3590, counted(renewed, HOUR, T0.plusSeconds(1)), "a word is taken once");
    }

    // what another instance spent and had not reported when the source said what is left is in the word: its report
    // adds only what was answered after it, so no unit counts twice
    @Test
    void aWordCountsWhatAnotherHadNotReportedOnce() {
        Allotments.Renewed two = Allotments.renew(Budget.EMPTY, report("two", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Allotments.Renewed one = Allotments.renew(two.budget(), report("one", HOUR, 3600, 0, 0, null),
                T0.plusMillis(100), PERIOD);
        two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 80, 30L), T0.plusMillis(200), PERIOD);
        assertEquals(30, granted(two, HOUR), "what it wants");
        // one spent 20 answered at 4 s, two 30 answered at 3 s; at 5 s the source says 3550 are left
        Spending.Use mine = new Spending.Use(HOUR, 3600, 20, 80, null, 0, said(HOUR, 3550, T0.plusSeconds(5)), NONE);
        one = Allotments.renew(two.budget(), report("one", mine, NONE, answered(T0.plusSeconds(4), 20)),
                T0.plusSeconds(10), PERIOD);
        assertEquals(50, counted(one, HOUR, T0.plusSeconds(10)), "what the source said was spent");
        Allotment marked = one.budget().lease("two").orElseThrow().allotments().getFirst();
        assertEquals(T0.plusSeconds(5), marked.counted());
        assertEquals(30, marked.counts(), "the units the word added, at most its allotment");
        NavigableMap<Long, Long> answered = answered(T0.plusSeconds(3), 30);
        answered.put(T0.plusSeconds(8).toEpochMilli(), 5L);
        two = Allotments.renew(one.budget(), report("two",
                new Spending.Use(HOUR, 3600, 35, 0, null, 0, null, NONE), NONE, answered), T0.plusSeconds(11), PERIOD);
        assertEquals(55, counted(two, HOUR, T0.plusSeconds(11)), "only what was answered after the word is new");
        assertNull(two.budget().lease("two").orElseThrow().allotments().getFirst().counted(), "once");
    }

    // what another instance reported after the source's word, before the word reached the store, is added to it
    @Test
    void aWordCountsWhatWasReportedAfterIt() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        two = Allotments.renew(two.budget(), report("two", new Spending.Use(HOUR, 3600, 30, 0, null, 0, null, NONE),
                NONE, answered(T0.plusSeconds(6), 30)), T0.plusSeconds(7), PERIOD);
        // the source said 3550 are left at 5 s: one's 20, and 30 dc did not spend
        Spending.Use mine = new Spending.Use(HOUR, 3600, 20, 80, null, 0, said(HOUR, 3550, T0.plusSeconds(5)), NONE);
        one = Allotments.renew(two.budget(), report("one", mine, NONE, answered(T0.plusSeconds(4), 20)),
                T0.plusSeconds(10), PERIOD);
        assertEquals(80, counted(one, HOUR, T0.plusSeconds(10)), "the word and what two spent after it");
    }

    // a renewal the source said has come frees what was counted before it, the buckets that ended by then
    @Test
    void aRenewalOfTheSourceFreesWhatWasCountedBeforeIt() {
        Allotments.Renewed renewed = Allotments.renew(Budget.EMPTY, report("one", ROLLING, 3600, 0, 0, null), T0,
                PERIOD);
        renewed = Allotments.renew(renewed.budget(), report("one", ROLLING, 3600, 50, 80, null),
                T0.plusSeconds(10), PERIOD);
        assertEquals(50, counted(renewed, ROLLING, T0.plusSeconds(10)));
        Instant renewal = T0.plus(Duration.ofMinutes(2));
        Spending.Use said = new Spending.Use(ROLLING, 3600, 7, 80, null, 0, null, renewal.toEpochMilli());
        renewed = Allotments.renew(renewed.budget(), report("one", said, NONE), renewal.plusSeconds(30), PERIOD);
        assertEquals(7, counted(renewed, ROLLING, renewal.plusSeconds(30)), "only what was spent after it");
    }

    // a hold one instance reports reaches the others at their renewal, and ends at its time
    @Test
    void aHoldReachesEveryInstance() {
        Instant until = T0.plus(Duration.ofMinutes(30));
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one",
                new Spending.Use(HOUR, 3600, 0, 0, null, 0, null, NONE), until.toEpochMilli()), T0, PERIOD);
        assertEquals(until, one.budget().state().holdUntil());
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        assertEquals(until.toEpochMilli(), two.holdUntil());
        Allotments.Renewed later = Allotments.renew(two.budget(), report("two", HOUR, 3600, 0, 0, null),
                until.plusSeconds(1), PERIOD);
        assertEquals(NONE, later.holdUntil(), "ended");
        assertNull(later.budget().state().holdUntil());
    }

    // given back, an allotment's unspent units are free for the others at once
    @Test
    void aReleaseCountsWhatWasSpentAndFreesTheRest() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Budget released = Allotments.release(one.budget(), report("one", HOUR, 3600, 30, 80, null), T0.plusSeconds(5));
        assertTrue(released.leases().isEmpty());
        Allotments.Renewed two = Allotments.renew(released, report("two", HOUR, 3600, 0, 0, null), T0.plusSeconds(6),
                PERIOD);
        assertEquals(80, granted(two, HOUR));
        assertEquals(30, counted(two, HOUR, T0.plusSeconds(6)));
    }

    // an attempt that needs more than the mean rate allows is granted what it needs, when the budget has it
    @Test
    void anAttemptThatNeedsMoreIsGrantedItsNeed() {
        Spending.Key day = new Spending.Key(Duration.ofDays(1), true);
        Spending.Use wants = new Spending.Use(day, 100, 0, 0, null, 40, null, NONE);
        assertEquals(40, granted(Allotments.renew(Budget.EMPTY, report("one", wants, NONE), T0, PERIOD), day));
    }

    // made-up renewals of up to five instances, each spending at most what it was granted, some crashing: the count
    // and the live allotments never pass the budget
    @Test
    void theCountAndTheLiveAllotmentsNeverPassTheBudget() {
        for (int seed = 0; seed < 200; seed++) {
            SplittableRandom random = new SplittableRandom(seed);
            Spending.Key key = new Spending.Key(Duration.ofMinutes(random.nextInt(1, 61)), random.nextBoolean());
            long units = random.nextLong(5, 500);
            int instances = random.nextInt(1, 6);
            long[] granted = new long[instances];
            String[] ids = new String[instances];
            for (int i = 0; i < instances; i++) {
                ids[i] = "i" + i;
            }
            Budget budget = Budget.EMPTY;
            Instant now = T0;
            List<String> broken = new ArrayList<>();
            for (int step = 0; step < 300; step++) {
                now = now.plusMillis(random.nextLong(100, 8_000));
                int i = random.nextInt(instances);
                if (random.nextInt(20) == 0) {
                    // crashed: it never reports again what it was granted, and starts again as another instance
                    granted[i] = 0;
                    ids[i] = "i" + i + "-" + step;
                    continue;
                }
                long spent = granted[i] == 0 ? 0 : random.nextLong(0, granted[i] + 1);
                Long wants = random.nextBoolean() ? null : spent;
                Allotments.Renewed renewed = Allotments.renew(budget, report(ids[i],
                        new Spending.Use(key, units, spent, granted[i], wants, random.nextLong(0, 4), null, NONE),
                        NONE), now, PERIOD);
                granted[i] = granted(renewed, key);
                budget = renewed.budget();
                Instant at = now;
                long live = budget.leases().stream().filter(lease -> lease.liveAt(at))
                        .flatMap(lease -> lease.allotments().stream()).mapToLong(Allotment::granted).sum();
                long count = counted(renewed, key, now);
                if (count + live > units) {
                    broken.add("seed " + seed + " step " + step + ": counted " + count + " and allotted " + live
                            + " of " + units);
                }
            }
            assertEquals(List.of(), broken);
        }
    }
}
