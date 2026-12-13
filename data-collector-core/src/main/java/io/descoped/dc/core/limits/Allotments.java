package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.Spent;
import io.descoped.dc.api.limits.StoredHost;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How instances of dc that share a store of host state share the units of a host's budgets ({@code budget n per
 * window}): a pure function of what the store keeps under the host's units key, what an instance reports, and the
 * time. A store applies it in one transaction ({@code HostStateStore.update}); it has no clock, no thread and no I/O of
 * its own.
 * <p>
 * <b>The key.</b> The units of a host are kept under {@value #KEY_PREFIX} and the host's name (a space, which no host
 * name and no egress has), never with the egress: a budget of units is the credential's, not the address's. Its state
 * holds the count (the units every instance spent that still count, by budget window, as {@link Spent}) and a hold
 * (a {@code Retry-After} longer than a pause); its leases, one per instance, hold the instances' {@link Allotment}s.
 * <p>
 * <b>A renewal</b> ({@link #renew}), every lease period with the lease on the host's budget: what the instance reports
 * spent since its last renewal is added to the count (at the time of the renewal, never earlier than it was spent, so
 * it counts at least as long as it would have); the leases that ended are dropped and their allotments counted as spent
 * (an instance that crashed may have spent them), and an instance whose own lease was dropped that way adds only what
 * it spent past that allotment; the source's word is taken: a renewal it said has come frees what was counted before
 * it, and what it said is left raises the count, once, to the budget less that and what was counted after it (what the
 * others had not reported then is counted by it once, so their next reports leave it out); a hold is the later of the
 * kept one and the reported one. Then the instance is granted its allotment of each budget it declares: what is left
 * (the budget, less the count, less the live allotments of the others) divided max-min fairly by what each instance
 * wants ({@link Leases#divide}; what none wants goes to the instance that renews), each grant at most the budget's mean
 * rate for two lease periods and a burst, counted over every live allotment together, not one instance's (so the
 * instances together spend evenly), or what one attempt needs when that is more. An instance whose first attempt waits
 * for more units than are free of a budget is granted none of any, and one whose fair part is less than that attempt
 * needs is granted what it needs when that is free: a part too small to start an attempt is of no use to it, and of
 * use to the others. So in every window the count and every live allotment never pass the budget.
 * <p>
 * <b>The owed part.</b> Units that no instance holds are what an instance that gets work can start on at once, whoever
 * renews next: so every live lease is owed a part of each budget it declares (the operator's documents call it the
 * floor), one burst ({@link Spending#burst}) or an equal part of what is left among the live leases and one more that
 * may join, whichever is less (none when that is less than a unit). A renewal grants the instance at least its owed
 * part, even when it wants less (its demand is what it spent, and an idle instance spent none), and what it takes of
 * the rest leaves free the owed parts that the other live leases lack, and the owed part of one that may join: that
 * one is granted it at its first renewal, which a gate makes before its first attempt, with no renewal of the others.
 * A renewal never takes the instance's own owed part, or what its first attempt needs, from itself, and never grants
 * past what the others' allotments leave free: a budget too small for an owed part for each is granted as before, to
 * the instances that renew first. A lease holds its owed part while it lives, idle or not (until its gate is dropped
 * after {@code data.collector.limits.idle}), so with k idle leases a busy instance holds about what that cap leaves
 * (two lease periods of mean rate and a burst, for all instances together) less k + 1 owed parts, which are each at
 * most an equal part of it among k + 2.
 * <p>
 * <b>A release</b> ({@link #release}): what the instance spent is added and its lease dropped, its allotment's unspent
 * units free for the others at once.
 */
final class Allotments {

    /**
     * The beginning of a host's units key.
     */
    static final String KEY_PREFIX = "units ";
    /**
     * A grant holds at most the mean rate of a budget for so many lease periods (and a burst).
     */
    static final int PERIODS = 2;

    // a demand without a bound
    private static final long ALL = Long.MAX_VALUE;

    private Allotments() {
    }

    /**
     * The units key of a host.
     *
     * @param host the host, in lower case
     * @return the key
     */
    static String key(String host) {
        return KEY_PREFIX + host;
    }

    /**
     * Whether a key of the store is a host's units key.
     *
     * @param key the key
     * @return {@code true} when it is
     */
    static boolean units(String key) {
        return key.startsWith(KEY_PREFIX);
    }

    /**
     * What an instance reports at a renewal.
     *
     * @param instance the instance
     * @param units    what it reports of its budgets
     */
    record Report(String instance, Spending.Units units) {
    }

    /**
     * A renewal: what the store keeps after it, and what the instance takes.
     *
     * @param budget    what the store keeps
     * @param inForce   the units of each budget in force, by its window: the lowest of what this instance and every
     *                  live lease of the others declare
     * @param granted   the units granted, by the budget's window
     * @param counted   the units every instance spent that count, by the budget's window
     * @param holdUntil until when a hold stops every start, in milliseconds since the epoch, or {@link Long#MIN_VALUE}
     * @param until     when the allotments end unless the lease is renewed, in milliseconds since the epoch
     */
    record Renewed(Budget budget, Map<Spending.Key, Long> inForce, Map<Spending.Key, Long> granted,
                   List<Spending.Kept> counted, long holdUntil, long until) {
    }

    /**
     * Renews the lease of an instance on a host's units, or grants it its first.
     *
     * @param budget what the store keeps under the units key
     * @param report what the instance reports
     * @param now    the time
     * @param period the lease period
     * @return what to keep, and the instance's allotments
     */
    static Renewed renew(Budget budget, Report report, Instant now, Duration period) {
        long t = now.toEpochMilli();
        Counts counts = counted(budget, report, t, now);
        List<Lease> others = counts.others();
        Instant expires = later(now, Share.times(period, Leases.EXPIRES_AFTER));
        Map<Spending.Key, Long> inForce = inForce(report, others);
        Map<Spending.Key, Long> granted = new LinkedHashMap<>();
        boolean useless = false;
        for (Spending.Use use : report.units().uses()) {
            long units = inForce.getOrDefault(use.key(), 0L);
            if (units > 0) {
                long grant = grant(use, units, counts.window(use.key()).spent(t), others, report.instance(), period);
                useless |= grant < 0;
                granted.put(use.key(), Math.max(0, grant));
            }
        }
        if (useless) {
            // a budget cannot give the first attempt what it waits for: units of the others are of no use to it
            granted.replaceAll((key, grant) -> 0L);
        }
        List<Allotment> allotments = new ArrayList<>();
        for (Spending.Use use : report.units().uses()) {
            if (inForce.getOrDefault(use.key(), 0L) > 0) {
                allotments.add(new Allotment(use.key().window(), use.key().fixed(), use.units(),
                        granted.get(use.key()), use.spent(), use.wants(), null, 0));
            }
        }
        List<Lease> kept = new ArrayList<>(others);
        kept.add(new Lease(report.instance(), 0, 0, 0, null, null, null, expires, allotments));
        StoredHost state = counts.state(now);
        return new Renewed(new Budget(state, kept), inForce, granted, counts.kept(t), counts.holdUntil(),
                expires.toEpochMilli());
    }

    /**
     * Gives the lease of an instance on a host's units back: what it spent is counted, and its lease and the leases
     * that ended are dropped.
     *
     * @param budget what the store keeps under the units key
     * @param report what the instance reports last
     * @param now    the time
     * @return what to keep
     */
    static Budget release(Budget budget, Report report, Instant now) {
        Counts counts = counted(budget, report, now.toEpochMilli(), now);
        return new Budget(counts.state(now), counts.others());
    }

    // the units of each budget in force: the lowest that this instance's report and the live leases of the others
    // declare for its window, so a budget of one text holds for the runs of every instance on the host
    private static Map<Spending.Key, Long> inForce(Report report, List<Lease> others) {
        Map<Spending.Key, Long> inForce = new LinkedHashMap<>();
        for (Spending.Use use : report.units().uses()) {
            if (use.units() > 0) {
                inForce.merge(use.key(), use.units(), Math::min);
            }
        }
        for (Lease other : others) {
            for (Allotment one : other.allotments()) {
                if (one.units() > 0) {
                    inForce.merge(key(one), one.units(), Math::min);
                }
            }
        }
        return inForce;
    }

    // the count after a report: the kept count, the ended leases' allotments, what the instance spent, the source's
    // word, and the hold
    private static Counts counted(Budget budget, Report report, long t, Instant now) {
        Counts counts = new Counts(budget.state());
        Lease mine = budget.lease(report.instance()).orElse(null);
        List<Lease> others = liveOthers(budget, report, counts, t, now);
        Spending.Units units = report.units();
        List<Spending.Key> reported = new ArrayList<>();
        Map<Spending.Key, Long> added = new LinkedHashMap<>();
        Map<Spending.Key, Long> skipped = new LinkedHashMap<>();
        for (Spending.Use use : units.uses()) {
            reported.add(use.key());
            UnitWindow window = counts.window(use.key());
            if (use.renewed() != Long.MIN_VALUE && use.renewed() <= t) {
                counts.renewedAt(use.key(), use.renewed(), t);
            }
            // a lease of its own that another dropped was counted whole: only what was spent past it is new
            long add = mine != null ? use.spent() : Math.max(0, use.spent() - use.granted());
            // what another instance's word counted already, what was answered by then, is in the count at the word's
            // time: it moves to now, so it counts once, and never less long
            Allotment own = mine == null ? null : allotment(mine, use.key());
            long skip = own == null || own.counted() == null ? 0
                    : Math.min(Math.min(add, own.counts()), units.answeredBy(own.counted().toEpochMilli()));
            if (skip > 0) {
                window.add(own.counted().toEpochMilli(), -skip);
            }
            window.add(t, add);
            added.put(use.key(), add);
            skipped.put(use.key(), skip);
        }
        others = floors(counts, units, added, skipped, others, t);
        if (mine != null) {
            // an allotment it no longer reports counts as spent
            mine.allotments().stream().filter(one -> !reported.contains(key(one)))
                    .forEach(one -> counts.window(key(one)).add(t, one.granted()));
        }
        counts.hold(units.holdUntil(), t);
        counts.others = others;
        return counts;
    }

    // the leases of the other instances that are live: those that ended are counted as spent, whole, since an instance
    // whose lease ended may have spent its allotment
    private static List<Lease> liveOthers(Budget budget, Report report, Counts counts, long t, Instant now) {
        List<Lease> others = new ArrayList<>();
        for (Lease lease : budget.leases()) {
            if (lease.instance().equals(report.instance())) {
                continue;
            }
            if (lease.liveAt(now)) {
                others.add(lease);
            } else {
                lease.allotments().forEach(one -> counts.window(key(one)).add(t, one.granted()));
            }
        }
        return others;
    }

    // the source's word of each budget that is newer than the one counted: the count is raised to it, and the others'
    // leases are marked with what they may have spent of the raise; returns the others' leases
    private static List<Lease> floors(Counts counts, Spending.Units units, Map<Spending.Key, Long> added,
                                      Map<Spending.Key, Long> skipped, List<Lease> others, long t) {
        List<Lease> marked = others;
        for (Spending.Use use : units.uses()) {
            Spending.Word said = use.said();
            if (said != null && use.units() > 0 && t < said.ends() && said.at() > counts.wordAt(use.key())) {
                marked = floor(counts, use, units, added.get(use.key()), skipped.get(use.key()), marked, t);
            }
        }
        return marked;
    }

    // takes what the source said is left of a budget at a time: everything answered by then counts in it, so the count
    // rises to the budget less it, and what was counted since the instance's last renewal (which may have been spent
    // after the word) on top. What the others spent and had not reported may be in it: their leases say until when, and
    // at most how many of the units the word added (shared out by their allotments), and their next reports leave out
    // what was answered by then, up to that. So no unit counts twice, and the count never falls below what dc counted
    // itself, whatever the source says. Returns the others' leases.
    private static List<Lease> floor(Counts counts, Spending.Use use, Spending.Units units, long added, long skipped,
                                     List<Lease> others, long t) {
        Spending.Key key = use.key();
        Spending.Word said = use.said();
        UnitWindow window = counts.window(key);
        UnitWindow before = new UnitWindow(key.window(), key.fixed());
        before.restore(said.counted());
        if (use.renewed() != Long.MIN_VALUE && use.renewed() <= t) {
            Counts.renewedAt(before, use.renewed(), t);
        }
        long since = Math.max(0, window.spent(t) - before.spent(t));
        // of what it added now, what was answered by the word is in it, and what a word counted before is not added
        long mineBefore = Math.clamp(units.answeredBy(said.at()) - skipped, 0, Math.max(0, added - skipped));
        long floor = Math.max(0, use.units() - said.left()) + Math.max(0, since - mineBefore);
        // what the count lacks was spent by the word's time
        long raised = Math.max(0, floor - window.spent(t));
        window.add(said.at(), raised);
        counts.said(key, said);
        Instant at = Instant.ofEpochMilli(said.at());
        List<Lease> marked = new ArrayList<>(others.size());
        for (Lease other : others) {
            List<Allotment> allotments = new ArrayList<>();
            for (Allotment one : other.allotments()) {
                long share = Math.min(raised, one.granted());
                if (!key(one).equals(key) || share == 0) {
                    allotments.add(one);
                    continue;
                }
                raised -= share;
                boolean earlier = one.counted() != null;
                allotments.add(new Allotment(one.window(), one.fixed(), one.units(), one.granted(), one.spent(),
                        one.wants(), earlier && one.counted().isAfter(at) ? one.counted() : at,
                        Spending.plus(earlier ? one.counts() : 0, share)));
            }
            marked.add(new Lease(other.instance(), other.share(), other.parts(), other.used(), other.wants(),
                    other.atOnce(), other.spacing(), other.expires(), allotments));
        }
        return marked;
    }

    private static Allotment allotment(Lease lease, Spending.Key key) {
        return lease.allotments().stream().filter(one -> key(one).equals(key)).findFirst().orElse(null);
    }

    // the grant of one budget to the instance: its fair part of what is left, or what its first attempt waits for when
    // that is more, at most what the others' allotments leave free; -1 when fewer are free than that attempt waits for
    private static long grant(Spending.Use use, long units, long counted, List<Lease> others, String instance,
                              Duration period) {
        long window = use.key().window().toMillis();
        double perPeriods = (double) units * period.toMillis() * PERIODS / window;
        long cap = Math.max((long) Math.ceil(perPeriods) + Spending.burst(units), use.need());
        long pool = Math.clamp(units - counted, 0, cap);
        List<Allotment> theirs = new ArrayList<>();
        for (Lease other : others) {
            other.allotments().stream().filter(one -> key(one).equals(use.key())).findFirst().ifPresent(theirs::add);
        }
        long othersHeld = theirs.stream().mapToLong(Allotment::granted).sum();
        long free = Math.max(0, pool - othersHeld);
        if (free == 0) {
            return use.need() > 0 ? -1 : 0;
        }
        int n = theirs.size() + 1;
        long[] demands = new long[n];
        double[] before = new double[n];
        String[] ids = new String[n];
        int i = 0;
        for (Lease other : others) {
            for (Allotment one : other.allotments()) {
                if (key(one).equals(use.key())) {
                    demands[i] = one.wants() == null ? ALL : one.wants();
                    before[i] = pool == 0 ? 0 : (double) one.granted() / pool;
                    ids[i] = other.instance();
                    i++;
                }
            }
        }
        demands[n - 1] = use.wants() == null ? ALL : Math.max(use.wants(), use.need());
        before[n - 1] = pool == 0 ? 0 : (double) use.granted() / pool;
        ids[n - 1] = instance;
        int[] fair = Leases.divide((int) Math.min(Integer.MAX_VALUE, pool), demands, before, ids, n - 1);
        // what no instance wants goes to the one that renews: the others take it back as they want it
        long unallocated = pool - Arrays.stream(fair).asLongStream().sum();
        if (use.need() > free) {
            // fewer units than its first attempt waits for are of no use to it, and of use to the others
            return -1;
        }
        // every live lease is owed a part, and one more that may join: what the grant takes leaves them free, but
        // never takes the renewer's own part or its need
        long owedEach = Math.min(Spending.burst(units), pool / (theirs.size() + 2));
        long owed = owedEach + theirs.stream().mapToLong(one -> Math.max(0, owedEach - one.granted())).sum();
        long keep = Math.clamp(use.need(), Math.min(owedEach, free), free);
        long limit = Math.max(free - owed, keep);
        long wanted = Math.max(Math.max(fair[n - 1] + Math.max(0, unallocated), owedEach), use.need());
        return Math.min(Math.min(wanted, limit), free);
    }

    private static Spending.Key key(Allotment allotment) {
        return new Spending.Key(allotment.window(), allotment.fixed());
    }

    private static Instant later(Instant now, Duration distance) {
        Instant last = Instant.ofEpochMilli(Long.MAX_VALUE);
        try {
            Instant later = now.plus(distance);
            return later.isAfter(last) ? last : later;
        } catch (DateTimeException | ArithmeticException _) {
            return last;
        }
    }

    // the count of a host's units being worked out, by the budget's window, with the hold and the live leases of the
    // other instances
    private static final class Counts {
        private final Map<Spending.Key, UnitWindow> windows = new LinkedHashMap<>();
        // the latest word of the source taken, by the budget's window
        private final Map<Spending.Key, Spending.Word> words = new LinkedHashMap<>();
        private long holdUntil = Long.MIN_VALUE;
        private List<Lease> others = List.of();

        Counts(StoredHost state) {
            if (state == null) {
                return;
            }
            for (Spent spent : state.spent()) {
                Spending.Kept kept = Spending.Kept.of(spent);
                window(kept.key()).restore(kept.buckets());
                if (kept.sourceLeft() >= 0) {
                    words.put(kept.key(), new Spending.Word(kept.sourceLeft(), kept.sourceAt(), kept.sourceEnds(),
                            null));
                }
            }
            if (state.holdUntil() != null) {
                holdUntil = state.holdUntil().toEpochMilli();
            }
        }

        UnitWindow window(Spending.Key key) {
            return windows.computeIfAbsent(key, one -> new UnitWindow(one.window(), one.fixed()));
        }

        // when the latest word of the source taken on a budget was said, or MIN_VALUE
        long wordAt(Spending.Key key) {
            Spending.Word word = words.get(key);
            return word == null ? Long.MIN_VALUE : word.at();
        }

        void said(Spending.Key key, Spending.Word word) {
            words.put(key, word);
        }

        // a renewal the source said has come: the buckets that ended by then count no more
        void renewedAt(Spending.Key key, long renewal, long t) {
            renewedAt(window(key), renewal, t);
        }

        static void renewedAt(UnitWindow window, long renewal, long t) {
            UnitWindow.Buckets buckets = window.buckets(t);
            long[] units = buckets.units().clone();
            for (int i = 0; i < units.length; i++) {
                if (Math.multiplyExact(buckets.first() + i + 1, buckets.millis()) <= renewal) {
                    units[i] = 0;
                }
            }
            window.clear();
            window.restore(new UnitWindow.Buckets(buckets.first(), buckets.millis(), units));
        }

        void hold(long until, long t) {
            holdUntil = Math.max(holdUntil, until);
            if (holdUntil <= t) {
                holdUntil = Long.MIN_VALUE;
            }
        }

        long holdUntil() {
            return holdUntil;
        }

        List<Lease> others() {
            return others;
        }

        // the windows with units that count, as an instance takes them
        List<Spending.Kept> kept(long t) {
            List<Spending.Kept> kept = new ArrayList<>();
            for (Map.Entry<Spending.Key, UnitWindow> each : windows.entrySet()) {
                if (each.getValue().spent(t) > 0) {
                    kept.add(new Spending.Kept(each.getKey(), each.getValue().buckets(t), -1, 0, 0));
                }
            }
            return kept;
        }

        // the state of the units key: the count, the latest word of the source taken while it holds, and the hold,
        // nothing learned of the host
        StoredHost state(Instant now) {
            long t = now.toEpochMilli();
            List<Spent> spent = new ArrayList<>();
            for (Map.Entry<Spending.Key, UnitWindow> each : windows.entrySet()) {
                Spending.Word word = words.get(each.getKey());
                boolean said = word != null && t < word.ends();
                if (each.getValue().spent(t) > 0 || said) {
                    spent.add(new Spending.Kept(each.getKey(), each.getValue().buckets(t), said ? word.left() : -1,
                            said ? word.at() : 0, said ? word.ends() : 0).spent());
                }
            }
            return new StoredHost(1, null, null, null, null, 0, null, now, spent,
                    holdUntil == Long.MIN_VALUE ? null : Instant.ofEpochMilli(holdUntil));
        }
    }
}
