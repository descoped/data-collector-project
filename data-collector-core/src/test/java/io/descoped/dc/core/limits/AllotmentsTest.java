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

    // 3600 an hour: the mean rate for two periods of ten seconds is 20, the burst 60: the most a grant holds is 80, of
    // which a floor for an instance that may join is left free (an equal part among the lease and that one, 40)
    @Test
    void theFirstGrantIsTheMeanRateForTwoPeriodsAndABurstLessAFloorForOneThatMayJoin() {
        Allotments.Renewed first = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        assertEquals(40, granted(first, HOUR));
        Lease lease = first.budget().lease("one").orElseThrow();
        assertEquals(List.of(new Allotment(Duration.ofHours(1), true, 3600, 40, 0, null, null, 0)), lease.allotments());
        assertEquals(T0.plus(PERIOD.multipliedBy(3)), lease.expires());
        assertEquals(T0.plus(PERIOD.multipliedBy(3)).toEpochMilli(), first.until());
        assertEquals(List.of(), first.budget().state().spent(), "nothing spent yet");
        assertEquals(1, first.budget().state().limit(), "the units key learns nothing of the host");
    }

    // two texts on one host declare 100 and 1000 an hour: the lower holds for both, so the count and the live allotments
    // never pass 100, whoever renews, and each instance is told the units in force
    @Test
    void aLowerBudgetAnotherInstanceDeclaresHoldsForTheRenewer() {
        Allotments.Renewed strict = Allotments.renew(Budget.EMPTY, report("strict", HOUR, 100, 0, 0, null), T0, PERIOD);
        assertEquals(100, strict.inForce().get(HOUR));
        Allotments.Renewed loose = Allotments.renew(strict.budget(), report("loose", HOUR, 1000, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        assertEquals(100, loose.inForce().get(HOUR), "the lower budget is in force for the one that declared more");
        for (int i = 1; i <= 60; i++) {
            Instant at = T0.plusSeconds(10L * i);
            long strictHeld = strict.budget().lease("strict").orElseThrow().allotments().getFirst().granted();
            long looseHeld = loose.budget().lease("loose").orElseThrow().allotments().getFirst().granted();
            strict = Allotments.renew(loose.budget(), report("strict", HOUR, 100, strictHeld, strictHeld, 10L), at,
                    PERIOD);
            loose = Allotments.renew(strict.budget(), report("loose", HOUR, 1000, looseHeld, looseHeld, 10L),
                    at.plusMillis(500), PERIOD);
            assertTrue(counted(loose, HOUR, at) + liveAllotted(loose.budget(), at, HOUR) <= 100,
                    "the count and the allotments pass the lower budget at period " + i + ": "
                            + counted(loose, HOUR, at) + " and " + liveAllotted(loose.budget(), at, HOUR));
        }
    }

    // a budget only another instance declares is in force for an instance that declares none of that window: it is
    // granted units of it and reports its use of it
    @Test
    void aWindowOnlyAnotherInstanceDeclaresIsInForceForTheRenewer() {
        Allotments.Renewed hourly = Allotments.renew(Budget.EMPTY, report("hourly", HOUR, 100, 0, 0, null), T0, PERIOD);
        Allotments.Renewed other = Allotments.renew(hourly.budget(), report("other", HOUR, 0, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        assertEquals(100, other.inForce().get(HOUR));
        assertTrue(granted(other, HOUR) > 0, "units of it are granted");
        assertEquals(0, other.budget().lease("other").orElseThrow().allotments().getFirst().units(),
                "and it declares none");
        Allotments.Renewed left = Allotments.renew(Allotments.release(other.budget(),
                report("hourly", HOUR, 100, 0, 0, null), T0.plusSeconds(2)), report("other", HOUR, 0, 0, 0, null),
                T0.plusSeconds(11), PERIOD);
        assertEquals(Map.of(), left.inForce(), "nothing is in force once the one that declared it has left");
    }

    // a second instance is granted at once the floor the first left free; as the first renews it is granted its fair
    // part, and the second then the rest
    @Test
    void twoInstancesTakeTurnsToFairParts() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        assertEquals(26, granted(two, HOUR), "an equal part of the budget among three: the floor the first left");
        one = Allotments.renew(two.budget(), report("one", HOUR, 3600, 40, 40, null), T0.plusSeconds(10), PERIOD);
        assertEquals(28, granted(one, HOUR), "its fair part, less the floor of one more that may join");
        assertEquals(40, counted(one, HOUR, T0.plusSeconds(10)), "what it spent is counted");
        two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 26, null), T0.plusSeconds(11), PERIOD);
        assertEquals(26, granted(two, HOUR));
    }

    // an instance that spent less than it was granted wants what it spent, but is owed its floor; the other takes the
    // rest, less the floor of one more that may join
    @Test
    void anInstanceWantsWhatItSpentButIsOwedItsFloor() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        one = Allotments.renew(one.budget(), report("one", HOUR, 3600, 5, 40, 5L), T0.plusSeconds(10), PERIOD);
        assertEquals(40, granted(one, HOUR), "alone, it is owed its floor, half the budget of units");
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null),
                T0.plusSeconds(11), PERIOD);
        assertEquals(26, granted(two, HOUR), "its floor, at once");
        one = Allotments.renew(two.budget(), report("one", HOUR, 3600, 5, 40, 5L), T0.plusSeconds(20), PERIOD);
        assertEquals(26, granted(one, HOUR), "it wants what it spent, and holds its floor");
        two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 26, null), T0.plusSeconds(21), PERIOD);
        assertEquals(28, granted(two, HOUR), "the rest, less a floor for one more");
    }

    // a crashed instance's allotment counts as spent once its lease ended, once; when it comes back, only what it spent
    // past that allotment is new
    @Test
    void theAllotmentOfALeaseThatEndedCountsAsSpentOnce() {
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("one", HOUR, 3600, 0, 0, null), T0, PERIOD);
        Instant ended = T0.plusSeconds(31);
        Allotments.Renewed two = Allotments.renew(one.budget(), report("two", HOUR, 3600, 0, 0, null), ended, PERIOD);
        assertEquals(40, counted(two, HOUR, ended), "the whole allotment");
        assertTrue(two.budget().lease("one").isEmpty(), "and the lease dropped");
        assertEquals(40, granted(two, HOUR));
        two = Allotments.renew(two.budget(), report("two", HOUR, 3600, 0, 40, 0L), ended.plusSeconds(1), PERIOD);
        assertEquals(40, counted(two, HOUR, ended), "counted once");
        Allotments.Renewed back = Allotments.renew(two.budget(), report("one", HOUR, 3600, 50, 40, null),
                ended.plusSeconds(2), PERIOD);
        assertEquals(50, counted(back, HOUR, ended), "what it spent past its allotment");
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
        assertEquals(5, granted(renewed, HOUR), "of the 10 left, half: the floor of one that may join stays free");
        renewed = Allotments.renew(renewed.budget(), report("one", said, NONE), T0.plusSeconds(1), PERIOD);
        assertEquals(3590, counted(renewed, HOUR, T0.plusSeconds(1)), "a word is taken once");
    }

    // what another instance spent and had not reported when the source said what is left is in the word: its report
    // adds only what was answered after it, so no unit counts twice
    @Test
    void aWordCountsWhatAnotherHadNotReportedOnce() {
        Allotments.Renewed two = Allotments.renew(Budget.EMPTY, report("two", HOUR, 36000, 0, 0, null), T0, PERIOD);
        Allotments.Renewed one = Allotments.renew(two.budget(), report("one", HOUR, 36000, 0, 0, null),
                T0.plusMillis(100), PERIOD);
        two = Allotments.renew(one.budget(), report("two", HOUR, 36000, 0, 80, 30L), T0.plusMillis(200), PERIOD);
        assertTrue(granted(two, HOUR) >= 30, "a budget of units whose floors leave it what it wants");
        // one spent 20 answered at 4 s, two 30 answered at 3 s; at 5 s the source says 35950 are left
        Spending.Use mine = new Spending.Use(HOUR, 36000, 20, 80, null, 0, said(HOUR, 35950, T0.plusSeconds(5)), NONE);
        one = Allotments.renew(two.budget(), report("one", mine, NONE, answered(T0.plusSeconds(4), 20)),
                T0.plusSeconds(10), PERIOD);
        assertEquals(50, counted(one, HOUR, T0.plusSeconds(10)), "what the source said was spent");
        Allotment marked = one.budget().lease("two").orElseThrow().allotments().getFirst();
        assertEquals(T0.plusSeconds(5), marked.counted());
        assertEquals(30, marked.counts(), "the units the word added, at most its allotment");
        NavigableMap<Long, Long> answered = answered(T0.plusSeconds(3), 30);
        answered.put(T0.plusSeconds(8).toEpochMilli(), 5L);
        two = Allotments.renew(one.budget(), report("two",
                new Spending.Use(HOUR, 36000, 35, 0, null, 0, null, NONE), NONE, answered), T0.plusSeconds(11), PERIOD);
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
        assertEquals(40, granted(two, HOUR));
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

    static final Spending.Key MINUTE = new Spending.Key(Duration.ofMinutes(1), false);

    // 600 a minute: the grant holds at most 210 (two periods of ten seconds at the mean rate, and a burst of 10), of
    // which one burst stays free: the instance that joins is granted it at once, whatever the first does
    @Test
    void anInstanceThatJoinsIsGrantedItsFloorAtOnce() {
        Allotments.Renewed west = Allotments.renew(Budget.EMPTY, report("west", MINUTE, 600, 0, 0, null), T0, PERIOD);
        assertEquals(200, granted(west, MINUTE), "alone it holds all but a floor, which is one burst");
        Allotments.Renewed east = Allotments.renew(west.budget(), report("east", MINUTE, 600, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        assertEquals(10, granted(east, MINUTE), "the floor: one burst, with no renewal of the first");
        assertEquals(210, liveAllotted(east.budget(), T0.plusSeconds(1), MINUTE));
        // the first renews, busy, and wants all it can get: the floor of the one that joined stays
        west = Allotments.renew(east.budget(), report("west", MINUTE, 600, 200, 200, null), T0.plusSeconds(10),
                PERIOD);
        assertTrue(granted(west, MINUTE) <= 200, "it leaves the floor of the second, and of one more that may join");
        assertTrue(liveAllotted(west.budget(), T0.plusSeconds(10), MINUTE)
                + counted(west, MINUTE, T0.plusSeconds(10)) <= 600);
    }

    // an instance that wants nothing is still owed its floor, whoever renews first: the busy one's grant leaves it
    // room, and it is granted it at its renewal
    @Test
    void anIdleInstanceIsOwedItsFloorWhateverTheBusyOneWants() {
        Allotments.Renewed east = Allotments.renew(Budget.EMPTY, report("east", MINUTE, 600, 0, 0, null), T0, PERIOD);
        Allotments.Renewed west = Allotments.renew(east.budget(), report("west", MINUTE, 600, 0, 0, null),
                T0.plusSeconds(1), PERIOD);
        // east spends nothing and wants none; west is busy and wants all it gets
        for (int period = 1; period < 6; period++) {
            Instant at = T0.plusSeconds(10L * period);
            long westHeld = granted(west, MINUTE);
            west = Allotments.renew(west.budget(), report("west", MINUTE, 600, 0, westHeld, null), at, PERIOD);
            long eastHeld = west.budget().lease("east").orElseThrow().allotments().getFirst().granted();
            east = Allotments.renew(west.budget(), report("east", MINUTE, 600, 0, eastHeld, 0L), at.plusMillis(500),
                    PERIOD);
            assertTrue(granted(east, MINUTE) >= 10, "owed its floor at period " + period + ": "
                    + granted(east, MINUTE));
            assertTrue(liveAllotted(east.budget(), at, MINUTE) + counted(east, MINUTE, at) <= 600);
            west = new Allotments.Renewed(east.budget(), west.inForce(), west.granted(), west.counted(), west.holdUntil(),
                    west.until());
        }
    }

    // 1 to 4 units a minute, three instances: a budget too small for a floor for each is never granted past, and the
    // instance that renews first holds what there is, as it did
    @Test
    void aBudgetTooSmallForFloorsIsNeverGrantedPast() {
        for (long units = 1; units <= 4; units++) {
            Budget budget = Budget.EMPTY;
            Instant at = T0;
            for (int round = 0; round < 6; round++) {
                for (String id : List.of("a", "b", "c")) {
                    at = at.plusMillis(700);
                    Allotments.Renewed renewed = Allotments.renew(budget, report(id, MINUTE, units, 0, 0, null), at,
                            PERIOD);
                    budget = renewed.budget();
                    assertTrue(liveAllotted(budget, at, MINUTE) + counted(renewed, MINUTE, at) <= units,
                            units + " units, round " + round + ", " + id);
                }
            }
            assertTrue(liveAllotted(budget, at, MINUTE) <= units);
        }
        Allotments.Renewed one = Allotments.renew(Budget.EMPTY, report("a", MINUTE, 1, 0, 0, null), T0, PERIOD);
        assertEquals(1, granted(one, MINUTE), "one unit: no floor is less than a whole unit, and the first holds it");
    }

    static long liveAllotted(Budget budget, Instant at, Spending.Key key) {
        return budget.leases().stream().filter(lease -> lease.liveAt(at)).flatMap(lease -> lease.allotments().stream())
                .filter(one -> one.window().equals(key.window()) && one.fixed() == key.fixed())
                .mapToLong(Allotment::granted).sum();
    }

    // made-up budgets, from a few units to many, and one instance that holds on while another joins at a time of its
    // own: the one that joins is granted its floor at its first renewal, whatever the first spent and wants
    @Test
    void aJoinerIsGrantedItsFloorAtItsFirstRenewal() {
        long[] sizes = {3, 7, 12, 60, 100, 600, 3600, 100_000};
        for (int seed = 0; seed < 300; seed++) {
            SplittableRandom random = new SplittableRandom(seed);
            Spending.Key key = new Spending.Key(Duration.ofMinutes(random.nextInt(1, 2000)), random.nextBoolean());
            long units = sizes[random.nextInt(sizes.length)] + random.nextInt(0, 7);
            Duration period = Duration.ofSeconds(random.nextInt(1, 61));
            Instant now = T0;
            Budget budget = Budget.EMPTY;
            long held = 0;
            int renewals = random.nextInt(1, 6);
            for (int i = 0; i < renewals; i++) {
                now = now.plusMillis(random.nextLong(100, period.toMillis() + 1));
                long spent = held == 0 ? 0 : random.nextLong(0, held + 1);
                Long wants = random.nextBoolean() ? null : spent;
                Allotments.Renewed first = Allotments.renew(budget, report("first", key, units, spent, held, wants),
                        now, period);
                held = granted(first, key);
                budget = first.budget();
            }
            now = now.plusMillis(random.nextLong(0, period.toMillis() + 1));
            Allotments.Renewed joined = Allotments.renew(budget, report("joiner", key, units, 0, 0, null), now,
                    period);
            long pool = Math.clamp(units - counted(joined, key, now), 0,
                    (long) Math.ceil((double) units * period.toMillis() * Allotments.PERIODS
                            / key.window().toMillis()) + Spending.burst(units));
            long owedEach = Math.min(Spending.burst(units), pool / 3);
            assertTrue(granted(joined, key) >= owedEach, "seed " + seed + ": " + granted(joined, key)
                    + " of a floor of " + owedEach + " (units " + units + ", pool " + pool + ")");
            assertTrue(liveAllotted(joined.budget(), now, key) + counted(joined, key, now) <= units, "seed " + seed);
        }
    }

    // made-up renewals of up to six instances on budgets from one unit up, some idle and some busy, some crashing: the
    // count and the live allotments never pass the budget
    @Test
    void theCountAndTheLiveAllotmentsNeverPassASmallBudgetEither() {
        long[] sizes = {1, 2, 3, 5, 8, 13, 60, 600, 3600};
        for (int seed = 1000; seed < 1300; seed++) {
            SplittableRandom random = new SplittableRandom(seed);
            Spending.Key key = new Spending.Key(Duration.ofSeconds(random.nextInt(30, 4000)), random.nextBoolean());
            long units = sizes[random.nextInt(sizes.length)];
            int instances = random.nextInt(2, 7);
            long[] granted = new long[instances];
            String[] ids = new String[instances];
            for (int i = 0; i < instances; i++) {
                ids[i] = "i" + i;
            }
            Budget budget = Budget.EMPTY;
            Instant now = T0;
            for (int step = 0; step < 400; step++) {
                now = now.plusMillis(random.nextLong(10, 12_000));
                int i = random.nextInt(instances);
                if (random.nextInt(25) == 0) {
                    granted[i] = 0;
                    ids[i] = "i" + i + "-" + step;
                    continue;
                }
                boolean idle = random.nextInt(3) == 0;
                long spent = idle || granted[i] == 0 ? 0 : random.nextLong(0, granted[i] + 1);
                Long wants = random.nextBoolean() ? null : spent;
                long need = random.nextInt(4) == 0 ? random.nextLong(0, 4) : 0;
                Allotments.Renewed renewed = Allotments.renew(budget, report(ids[i],
                        new Spending.Use(key, units, spent, granted[i], wants, need, null, NONE), NONE), now, PERIOD);
                granted[i] = granted(renewed, key);
                budget = renewed.budget();
                assertTrue(granted[i] >= 0, "seed " + seed + " step " + step);
                long live = liveAllotted(budget, now, key);
                long count = counted(renewed, key, now);
                assertTrue(count + live <= units, "seed " + seed + " step " + step + ": counted " + count
                        + " and allotted " + live + " of " + units);
            }
        }
    }

    // one busy instance and k idle ones on 600 a minute (a pool of 210, a burst of 10): every idle lease holds its owed
    // part, which is the burst or an equal part of the pool among the k + 2 (the idle, the busy and one that may
    // join), whichever is less, and the busy instance holds the pool less k + 1 of those, never less than its own
    @Test
    void aBusyInstanceHoldsThePoolLessTheOwedPartsOfTheIdleOnes() {
        long pool = 210;
        for (int idle : new int[]{1, 5, 19, 30, 60}) {
            long owedEach = Math.min(10, pool / (idle + 2));
            Allotments.Renewed busy = Allotments.renew(Budget.EMPTY, report("busy", MINUTE, 600, 0, 0, null), T0,
                    PERIOD);
            Budget budget = busy.budget();
            Instant at = T0;
            long busyHeld = granted(busy, MINUTE);
            long[] held = new long[idle];
            // the idle ones join, one after another, and then every one renews, idle ones first, a few periods over
            for (int i = 0; i < idle; i++) {
                at = at.plusMillis(100);
                Allotments.Renewed joined = Allotments.renew(budget, report("idle" + i, MINUTE, 600, 0, 0, null), at,
                        PERIOD);
                held[i] = granted(joined, MINUTE);
                budget = joined.budget();
            }
            for (int round = 1; round <= 3; round++) {
                for (int i = 0; i < idle; i++) {
                    at = at.plusMillis(10);
                    Allotments.Renewed again = Allotments.renew(budget,
                            report("idle" + i, MINUTE, 600, 0, held[i], 0L), at, PERIOD);
                    held[i] = granted(again, MINUTE);
                    budget = again.budget();
                }
                at = at.plusMillis(10);
                busy = Allotments.renew(budget, report("busy", MINUTE, 600, 0, busyHeld, null), at, PERIOD);
                busyHeld = granted(busy, MINUTE);
                budget = busy.budget();
            }
            for (int i = 0; i < idle; i++) {
                assertEquals(owedEach, held[i], idle + " idle: the owed part of idle" + i);
            }
            assertEquals(Math.max(pool - (idle + 1) * owedEach, owedEach), busyHeld,
                    idle + " idle: the busy one holds");
            assertTrue(liveAllotted(budget, at, MINUTE) + counted(busy, MINUTE, at) <= 600, idle + " idle");
        }
    }
}
