package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * How instances share a host's budget, on plain values and a given time: grants, renewals, rebalancing by use, expiry,
 * the release of a lease, the lowest ceiling, blocks across instances, a spacing divided, and that the shares of the
 * live leases never pass the budget, whatever the order of the renewals. Each instance is modelled as a gate is: it
 * has as many attempts in flight as it was granted when it is busy, and reports them.
 */
class LeasesTest {

    static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");
    static final Duration LEASE = Duration.ofSeconds(10);
    static final Duration FORGET = Duration.ofDays(7);

    // the instances: what each was granted at once at its last renewal (0 while it holds nothing)
    static final class Model {
        Budget budget = Budget.EMPTY;
        final Map<String, Integer> granted = new HashMap<>();

        // a renewal of a busy instance: it used and has in flight all it was granted, and wants more
        Leases.Renewed busy(String instance, Integer atOnce, Instant now) {
            int had = granted.getOrDefault(instance, 0);
            return renew(new Leases.Report(instance, had, had, null, atOnce, null, null, false), now);
        }

        // a renewal of an instance that used and wants so many at once, with them in flight
        Leases.Renewed using(String instance, int used, Integer atOnce, Instant now) {
            return renew(new Leases.Report(instance, used, used, used, atOnce, null, null, false), now);
        }

        Leases.Renewed renew(Leases.Report report, Instant now) {
            Leases.Renewed renewed = Leases.renew(budget, report, now, LEASE, FORGET);
            budget = renewed.budget();
            Share share = renewed.share();
            granted.put(report.instance(), share.hold() || share.atOnce() == null ? 0 : share.atOnce());
            return renewed;
        }

        int live(Instant now) {
            return budget.leases().stream().filter(lease -> lease.liveAt(now)).mapToInt(Lease::share).sum();
        }

        List<Integer> granted(String... instances) {
            List<Integer> all = new ArrayList<>();
            for (String instance : instances) {
                all.add(granted.getOrDefault(instance, 0));
            }
            return all;
        }
    }

    @Test
    void thatABudgetWithNothingBoundedIsNotDivided() {
        Model model = new Model();
        Leases.Renewed first = model.busy("a", null, T0);
        assertEquals(new Share(false, null, null, 1, false), first.share());
        Lease lease = first.budget().lease("a").orElseThrow();
        assertEquals(0, lease.parts(), "the whole");
        assertEquals(T0.plus(LEASE.multipliedBy(3)), lease.expires(), "three lease periods");
        Leases.Renewed second = model.busy("b", null, T0);
        assertEquals(2, second.share().instances());
        assertNull(second.share().atOnce());
    }

    // the first takes what is free; the others get theirs as the holder renews, gives it up and its places drain;
    // then each holds its fair part, and the budget is never passed
    @Test
    void thatSharesConvergeToFairPartsWithinTheBudget() {
        Model model = new Model();
        assertEquals(6, model.busy("a", 6, T0).share().atOnce(), "alone, all of it");
        Leases.Renewed b = model.busy("b", 6, T0);
        assertTrue(b.share().hold(), "nothing free yet: it holds until a renewal grants a part");
        assertEquals(2, b.share().instances());
        model.busy("c", 6, T0);
        Instant now = T0;
        for (int round = 0; round < 4; round++) {
            now = now.plus(LEASE);
            for (String instance : List.of("a", "b", "c")) {
                model.busy(instance, 6, now);
                assertTrue(model.live(now) <= 6, "never past the budget: " + model.budget.leases());
            }
        }
        assertEquals(List.of(2, 2, 2), model.granted("a", "b", "c"));
        assertEquals(new Share(false, 2, null, 3, false), model.busy("a", 6, now).share());
    }

    // an idle instance gives its unused share to the busy ones; when it wants again it gets its part back
    @Test
    void thatAnIdleInstanceGivesItsShareToTheBusyOnes() {
        Model model = new Model();
        Instant now = T0;
        for (int round = 0; round < 4; round++) {
            model.busy("a", 6, now);
            model.busy("b", 6, now);
            now = now.plus(LEASE);
        }
        assertEquals(List.of(3, 3), model.granted("a", "b"));
        model.using("b", 0, 6, now);
        assertEquals(0, model.granted.get("b"), "it used nothing, and wants nothing");
        model.busy("a", 6, now);
        assertEquals(6, model.granted.get("a"), "the busy one has it all");
        now = now.plus(LEASE);
        assertTrue(model.busy("b", 6, now).share().hold(), "it wants again: nothing is free until the busy one renews");
        model.busy("a", 6, now);
        now = now.plus(LEASE);
        model.busy("b", 6, now);
        model.busy("a", 6, now);
        now = now.plus(LEASE);
        model.busy("b", 6, now);
        assertEquals(List.of(3, 3), model.granted("a", "b"), "its part back");
    }

    // a crashed instance's lease counts until it expires, three lease periods after its renewal; then it is dropped
    @Test
    void thatALeaseExpiresAndItsShareReturns() {
        Model model = new Model();
        model.using("a", 2, 4, T0);
        model.busy("b", 4, T0);
        assertEquals(2, model.granted.get("b"));
        Instant before = T0.plus(LEASE.multipliedBy(3)).minusMillis(1);
        model.busy("b", 4, before);
        assertEquals(2, model.granted.get("b"), "a's lease still counts");
        Instant after = T0.plus(LEASE.multipliedBy(3));
        Leases.Renewed renewed = model.busy("b", 4, after);
        assertEquals(4, renewed.share().atOnce(), "a's lease expired: its share returned");
        assertFalse(renewed.budget().lease("a").isPresent(), "and it is dropped");
        assertEquals(1, renewed.share().instances());
    }

    // an instance that stops gives its lease back: the others take its part at their next renewal
    @Test
    void thatALeaseGivenBackFreesItsShare() {
        Model model = new Model();
        model.using("a", 2, 4, T0);
        model.busy("b", 4, T0);
        model.budget = Leases.release(model.budget, new Leases.Report("a", 2, 0, 0, 4, null, null, false), T0,
                FORGET);
        assertFalse(model.budget.lease("a").isPresent());
        assertEquals(4, model.busy("b", 4, T0.plusSeconds(1)).share().atOnce());
    }

    // two instances that both want the one part take turns, lease by lease
    @Test
    void thatOnePartIsTakenInTurns() {
        Model model = new Model();
        Map<String, Integer> turns = new HashMap<>(Map.of("a", 0, "b", 0));
        Instant now = T0;
        for (int round = 0; round < 8; round++) {
            for (String instance : List.of("a", "b")) {
                Leases.Renewed renewed = model.busy(instance, 1, now);
                assertTrue(model.live(now) <= 1);
                if (!renewed.share().hold()) {
                    turns.merge(instance, 1, Integer::sum);
                }
            }
            now = now.plus(LEASE);
        }
        assertTrue(turns.get("a") >= 2 && turns.get("b") >= 2, "each has turns: " + turns);
    }

    // only a rate declared: it is divided among the instances that use the host, a thousand parts
    @Test
    void thatASpacingAloneIsDividedAmongTheInstancesThatUseTheHost() {
        Duration spacing = Duration.ofMillis(100);
        Model model = new Model();
        Leases.Report a = new Leases.Report("a", 1, 1, null, null, spacing, null, false);
        Leases.Report b = new Leases.Report("b", 1, 1, null, null, spacing, null, false);
        model.renew(a, T0);
        model.renew(b, T0);
        Instant now = T0.plus(LEASE);
        model.renew(a, now);
        Leases.Renewed renewed = model.renew(b, now);
        assertEquals(new Share(false, null, Duration.ofMillis(200), 2, false), renewed.share(),
                "each half the rate: twice the spacing");
        assertEquals(1000, renewed.budget().lease("b").orElseThrow().parts());
    }

    // a block met by one is written with the lowest ceiling: half of what the instances had in flight together
    @Test
    void thatABlockLowersTheCeilingToHalfOfWhatTheInstancesHadInFlight() {
        Model model = new Model();
        model.using("a", 4, null, T0);
        model.using("b", 4, null, T0);
        StoredHost.Block block = new StoredHost.Block(T0.plus(Duration.ofMinutes(15)), "BLOCKED", "a challenge", 1);
        // a met it at 4 at once: its own ceiling is 2; b had 4 in flight
        StoredHost learned = new StoredHost(1, 2, 2, null, block, 1, T0, T0, List.of(), null);
        Leases.Renewed renewed = model.renew(new Leases.Report("a", 4, 1, 4, null, null, learned, true), T0);
        StoredHost kept = renewed.budget().state();
        assertEquals(block, kept.block());
        assertEquals(4, kept.ceiling(), "half of 4 and 4");
        assertTrue(renewed.share().hold(), "b holds the whole it had before anything was bounded, until it renews");

        StoredHost higher = new StoredHost(1, 5, 5, null, new StoredHost.Block(T0.plus(Duration.ofMinutes(20)),
                "BLOCKED", "a challenge", 2), 2, T0.plusSeconds(1), T0.plusSeconds(1), List.of(), null);
        kept = Leases.renew(renewed.budget(), new Leases.Report("b", 4, 4, 4, null, null, higher, true),
                T0.plusSeconds(1), LEASE, FORGET).budget().state();
        assertEquals(4, kept.ceiling(), "the lowest ceiling is kept");
        assertEquals(2, kept.block().count(), "the later block, counted as the more");
        assertEquals(2, kept.blocks(), "the blocks so far, the more of the two");
        assertEquals(T0.plus(Duration.ofMinutes(20)), kept.block().until());

        StoredHost unaware = new StoredHost(8, null, null, null, null, 0, null, T0.plusSeconds(2), List.of(), null);
        kept = Leases.renew(renewed.budget(), new Leases.Report("b", 4, 4, 4, null, null, unaware, false),
                T0.plusSeconds(2), LEASE, FORGET).budget().state();
        assertEquals(block, kept.block(), "an instance that did not meet the block does not end it");
        assertEquals(4, kept.ceiling());
        assertEquals(8, kept.limit(), "what it learned is written");

        assertNull(Leases.cleared(renewed.budget(), T0.plusSeconds(3)).state().block(), "an operator clears it");
        Instant later = T0.plus(FORGET).plusSeconds(1);
        assertNull(Leases.ceilingInForce(kept, later, FORGET), "the ceiling rises again after the forget time");
    }

    // a property: whatever instances renew, in whatever order, with whatever use and caps, and whichever stop or
    // expire, the shares of the live leases never pass the budget, and a share granted is within it
    @Test
    void thatTheLiveSharesNeverPassTheBudget() {
        SplittableRandom random = new SplittableRandom(7);
        for (int run = 0; run < 200; run++) {
            Model model = new Model();
            Instant now = T0;
            int cap = 1 + random.nextInt(8);
            List<String> instances = new ArrayList<>(List.of("a", "b", "c", "d").subList(0, 1 + random.nextInt(4)));
            for (int step = 0; step < 60; step++) {
                now = now.plusMillis(random.nextInt(12_000));
                String instance = instances.get(random.nextInt(instances.size()));
                Instant at = now;
                if (model.budget.lease(instance).filter(lease -> lease.liveAt(at)).isEmpty()) {
                    // its lease expired: it was killed (a live instance renews every lease period), and starts anew
                    model.granted.remove(instance);
                }
                int had = model.granted.getOrDefault(instance, 0);
                int inFlight = had == 0 ? 0 : random.nextInt(had + 1);
                int used = Math.max(inFlight, had == 0 ? 0 : random.nextInt(had + 1));
                Integer wants = random.nextBoolean() ? null : random.nextInt(cap + 1);
                Leases.Report report = new Leases.Report(instance, used, inFlight, wants, cap, null, null, false);
                if (random.nextInt(10) == 0) {
                    model.budget = Leases.release(model.budget, report, now, FORGET);
                    model.granted.remove(instance);
                    continue;
                }
                Leases.Renewed renewed = model.renew(report, now);
                assertTrue(model.live(now) <= cap, "run " + run + " step " + step + ": " + model.budget.leases());
                if (!renewed.share().hold()) {
                    assertTrue(renewed.share().atOnce() >= 1 && renewed.share().atOnce() <= cap);
                }
            }
        }
    }
}
