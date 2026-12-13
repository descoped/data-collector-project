package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Spent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * The budgets of one host: so many units per window, each attempt spending its cost before it starts and what its
 * answer adds when that is in. Pure, as the {@link Controller} is: no clock, no thread, no I/O; the time is a value
 * given on every call, on the wall clock in milliseconds since the epoch (a fixed window is on the wall clock).
 * <p>
 * <b>Room.</b> An attempt may start when every budget in force has room for its cost: the units of the budget, less
 * what counts in its window ({@link UnitWindow}), less what the attempts in flight may still add (the reserve they
 * hold), less the reserve this one would hold, cover its cost; the source's word, when it said what is left, has room
 * as well; and the budget's rate clock allows it. Units are spent when the attempt starts, in every budget kept (one
 * that no run declares now counts too, so a later run that declares it knows what was spent).
 * <p>
 * <b>Even spending.</b> Each budget has a rate clock (a token bucket): its mean rate (the units per window) and a burst
 * of one sixtieth of the budget, rounded up ({@link #BURST_SHARE}); an attempt starts when the clock holds its cost,
 * or a whole burst when its cost is larger. What an answer adds is taken from the clock too.
 * <p>
 * <b>The reserve.</b> For each cost line that reads the answer, the most one answer of it added within the longest
 * window of the host is what each attempt of it in flight holds back, at most what leaves its cost room in the
 * smallest budget. So a window is passed only by what the first answers of a window add, at most one answer for each
 * place in flight.
 * <p>
 * <b>The source's word.</b> A number left read from an answer bounds what is spent from then until the window it
 * speaks of ends (when it renews, or else the end of dc's window): the lower of dc's count and the source's holds. A
 * time the source says the budget renews at frees, once it has come, every unit spent before it. A hold (a
 * {@code Retry-After} longer than a pause, on a host with a budget) stops every start until its time.
 * <p>
 * <b>Shared.</b> When instances of dc share a store of host state, each budget has an allotment: the units this
 * instance may spend until its lease on the host's units ends, granted at each renewal ({@link Allotments}). An
 * attempt then starts only when its allotment, less what was spent of it and what the attempts in flight hold, covers
 * its cost and its reserve as well; else it waits for a renewal ({@link Earliest#renewal()}). Each renewal reports what
 * was spent since the last ({@link #units}), the reserve of the attempts in flight among it (paid ahead: what their
 * answers add within it is not spent again), and takes the count of every instance in place of this instance's window
 * ({@link #allot}). Until the first grant, and once the lease has ended without a renewal, the allotment is none.
 * <p>
 * Not safe for threads: the gate of the host calls it under its lock.
 */
final class Spending {

    /**
     * The share of a budget its rate clock holds at most: a sixtieth.
     */
    static final int BURST_SHARE = 60;

    private static final long NONE = Long.MIN_VALUE;
    // the longest a hold lasts, whatever the windows
    private static final long LONGEST_HOLD = Duration.ofDays(1).toMillis();

    // every budget seen on the host, by its window: those no run declares now have no units, and only count
    private final Map<Key, Count> budgets = new LinkedHashMap<>();
    // the most one answer of a cost line added lately, by the line
    private final Map<Object, SlidingMax> reserves = new HashMap<>();
    // the reserve the attempts in flight hold, and the part of it reported spent ahead to a shared store
    private long held;
    private long prepaid;
    private long holdUntil = NONE;
    // shared: a hold this instance read in an answer and has not reported yet
    private long heard = NONE;
    // whether the budgets are shared through allotments; until when the allotments hold; whether one held an attempt
    // back since the last report, and the most units such an attempt needed
    private boolean shared;
    private long allotUntil = NONE;
    private boolean unitsWanted;
    private long need;
    // shared: when this instance last renewed its lease on the units; the cost of each attempt started since the last
    // report that has no answer yet, and the units spent whose answers were in, by the second; what the report being
    // renewed holds of both
    private long allottedAt = NONE;
    private final Map<Spend, Long> unanswered = new IdentityHashMap<>();
    private final TreeMap<Long, Long> answered = new TreeMap<>();
    private Set<Spend> reportedUnanswered = Set.of();
    private NavigableMap<Long, Long> reportedAnswered = Collections.emptyNavigableMap();
    // the most seconds of answers kept between two reports: older ones are taken as later, which a word counts less
    private static final int ANSWERED_KEPT = 1024;

    /**
     * A budget's window: its length and whether it is fixed. Two budgets of one window are one: the lower holds.
     *
     * @param window the length
     * @param fixed  whether its windows are fixed from the epoch (midnight UTC), else rolling
     */
    record Key(Duration window, boolean fixed) {

        /**
         * Checks the key.
         *
         * @throws NullPointerException when the window is {@code null}
         */
        Key {
            Objects.requireNonNull(window, "window");
        }
    }

    /**
     * What an attempt spends: the units before it starts, the cost line it was costed by (whose reserve it holds when
     * its answer may add units), and whether its answer may add units.
     *
     * @param units the units it spends before it starts, 0 or more
     * @param line  the cost line, or {@code null} for the cost of 1 without a line
     * @param reads whether its answer may add units, or replace its cost
     */
    record Charge(long units, Object line, boolean reads) {

        /**
         * One unit, no line: what an attempt costs when no cost line holds for it.
         */
        static final Charge ONE = new Charge(1, null, false);

        /**
         * Checks the charge.
         *
         * @throws IllegalArgumentException when the units are below zero
         */
        Charge {
            if (units < 0) {
                throw new IllegalArgumentException("A cost is 0 units or more, not " + units);
            }
        }
    }

    /**
     * What one attempt spent when it started, and the reserve it holds until its answer is in or it is given up.
     *
     * @param at       when it started
     * @param charge   what it spent
     * @param reserved the reserve it holds
     */
    record Spend(long at, Charge charge, long reserved) {
    }

    /**
     * When an attempt may start.
     *
     * @param at      the earliest time: the time asked for when it may start now; {@link Long#MAX_VALUE} when it never
     *                may (its cost is above a budget), or when only answers in flight can make room
     * @param by      the budget that holds it back latest, or {@code null} when none does (a hold, or nothing)
     * @param answers whether answers in flight give back what holds it back: it waits for them, or until {@code at}
     * @param renewal whether an allotment holds it back: it waits for a renewal of the lease to grant units
     */
    record Earliest(long at, Key by, boolean answers, boolean renewal) {
    }

    /**
     * What one budget holds now, as the health shows it.
     *
     * @param key        its window
     * @param units      its units
     * @param spent      the units that count in its window now
     * @param reserved   the reserve the attempts in flight hold
     * @param left       what is left of it now: the units, less what was spent and what is held
     * @param renews     when units of it come free next, in milliseconds since the epoch, or {@code null} when none
     *                   is spent
     * @param sourceLeft what the source last said is left, less what was spent since, or {@code null} when it said
     *                   nothing that holds now
     * @param holdUntil  until when a hold stops every start, or {@code null}
     * @param total      the units spent of it since the gate was made, as a counter counts them
     * @param allot      this instance's allotment of it when the budgets are shared, else {@code null}
     */
    record View(Key key, long units, long spent, long reserved, long left, Long renews, Long sourceLeft,
                Long holdUntil, long total, Allot allot) {
    }

    /**
     * This instance's allotment of a budget, as it holds it now.
     *
     * @param granted   the units the last renewal granted (0 before the first)
     * @param spent     the units spent of them since: what was spent, and what the attempts in flight hold
     * @param left      what an attempt may still start on: the units not spent, 0 once the lease ended
     * @param grantedAt when the last renewal granted them, in milliseconds since the epoch, or {@code null} before
     *                  the first
     * @param until     when they end unless the lease is renewed, in milliseconds since the epoch, or {@code null}
     *                  before the first renewal
     */
    record Allot(long granted, long spent, long left, Long grantedAt, Long until) {
    }

    /**
     * What a store keeps of one budget's window: the units that count, by bucket, and the source's last word.
     *
     * @param key        the window
     * @param buckets    the units by bucket
     * @param sourceLeft what the source last said is left, or -1
     * @param sourceAt   when it said it, in milliseconds since the epoch
     * @param sourceEnds when its word ends, in milliseconds since the epoch
     */
    record Kept(Key key, UnitWindow.Buckets buckets, long sourceLeft, long sourceAt, long sourceEnds) {

        /**
         * What a store keeps of a budget, as a gate counts it.
         *
         * @param spent what the store keeps
         * @return the window
         */
        static Kept of(Spent spent) {
            long millis = spent.bucket().toMillis();
            long[] units = spent.units().stream().mapToLong(Long::longValue).toArray();
            return new Kept(new Key(spent.window(), spent.fixed()),
                    new UnitWindow.Buckets(Math.floorDiv(spent.first().toEpochMilli(), millis), millis, units),
                    spent.sourceLeft() == null ? -1 : spent.sourceLeft(),
                    spent.sourceAt() == null ? 0 : spent.sourceAt().toEpochMilli(),
                    spent.sourceEnds() == null ? 0 : spent.sourceEnds().toEpochMilli());
        }

        /**
         * The window as a store keeps it: the buckets from the first with units to the last.
         *
         * @return what the store keeps
         */
        Spent spent() {
            long[] units = buckets.units();
            int from = 0;
            while (from < units.length && units[from] == 0) {
                from++;
            }
            int to = units.length;
            while (to > from && units[to - 1] == 0) {
                to--;
            }
            List<Long> counted = new ArrayList<>(to - from);
            for (int i = from; i < to; i++) {
                counted.add(units[i]);
            }
            boolean said = sourceLeft >= 0;
            return new Spent(key.window(), key.fixed(),
                    Instant.ofEpochMilli(Math.multiplyExact(buckets.first() + from, buckets.millis())),
                    Duration.ofMillis(buckets.millis()), counted, said ? sourceLeft : null,
                    said ? Instant.ofEpochMilli(sourceAt) : null, said ? Instant.ofEpochMilli(sourceEnds) : null);
        }
    }

    /**
     * What this instance reports of one budget at a renewal of its lease on the host's units.
     *
     * @param key        the budget's window
     * @param units      its units in force, 0 when no run declares it now
     * @param spent      the units spent since the last report, the reserve of the attempts in flight among them
     * @param granted    the units of the allotment it held
     * @param wants      what it could use in a lease period (what it spent), or {@code null} when its allotment held an
     *                   attempt back
     * @param need       the most units an attempt held back by its allotment needed, 0 for none
     * @param said       what the source said is left, read since the last renewal, or {@code null}
     * @param renewed    the latest time the source said the budget renews at that has come, in milliseconds since the
     *                   epoch, or {@link Long#MIN_VALUE}
     */
    record Use(Key key, long units, long spent, long granted, Long wants, long need, Word said, long renewed) {
    }

    /**
     * What the source said is left of a budget, read since this instance last renewed its lease on the host's units.
     *
     * @param left    the units the source said are left, as it said it
     * @param at      when its answer was in, in milliseconds since the epoch
     * @param ends    when its word ends (the source's renewal, or else the end of dc's window)
     * @param counted the count of every instance this instance took at its last renewal, before the word
     */
    record Word(long left, long at, long ends, UnitWindow.Buckets counted) {
    }

    /**
     * What this instance reports of its budgets at a renewal.
     *
     * @param uses      each budget it counts
     * @param open      the reserve of the attempts in flight reported among what was spent
     * @param holdUntil until when a hold it read in an answer since it last reported one stops every start, or
     *                  {@link Long#MIN_VALUE}: a hold reported once is the store's, which an operator may clear
     * @param answered  the units among what was spent whose answers were in, by the last millisecond of the second
     *                  they were in: what a source's word read later may count already
     */
    record Units(List<Use> uses, long open, long holdUntil, NavigableMap<Long, Long> answered) {

        /**
         * Checks the report.
         */
        Units {
            answered = Collections.unmodifiableNavigableMap(new TreeMap<>(answered));
        }

        /**
         * The units among what was spent whose answers were in by a time.
         *
         * @param at the time, in milliseconds since the epoch
         * @return the units, 0 or more
         */
        long answeredBy(long at) {
            return Math.max(0, answered.headMap(at, true).values().stream().mapToLong(Long::longValue).sum());
        }
    }

    /**
     * Sets the budgets in force: those the runs on the host declare now, combined (of two of one window, the lower).
     * A budget that no run declares any more keeps what was spent in it, and holds nothing back.
     *
     * @param units the units of each budget in force, by its window
     * @param now   the time
     */
    void rules(Map<Key, Long> units, long now) {
        advance(now);
        for (Map.Entry<Key, Long> rule : units.entrySet()) {
            budgets.computeIfAbsent(rule.getKey(), key -> new Count(new UnitWindow(key.window(), key.fixed())));
        }
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            long declared = Math.max(0, units.getOrDefault(each.getKey(), 0L));
            count.declared = declared;
            long inForce = inForce(count);
            if (count.units == 0 && inForce > 0) {
                // a budget that comes in force starts with a full rate clock
                count.tokens = (double) burst(inForce);
                count.tokensAt = now;
            }
            if (shared && count.allotted < 0) {
                // shared: no units until a renewal grants some
                count.allotted = 0;
            }
            count.units = inForce;
        }
    }

    /**
     * Whether a budget is in force on the host.
     *
     * @return {@code true} when a run declares one
     */
    boolean budgeted() {
        return budgets.values().stream().anyMatch(count -> count.declared > 0);
    }

    // the units in force of a budget: the lowest of what a run on this instance declares and what the renewal last
    // took in of the leases of every instance (0 for none)
    private long inForce(Count count) {
        if (count.declared > 0) {
            return count.stored > 0 ? Math.min(count.declared, count.stored) : count.declared;
        }
        return count.stored;
    }

    /**
     * When an attempt of a cost may start.
     *
     * @param now    the time
     * @param charge its cost
     * @return when
     */
    Earliest earliest(long now, Charge charge) {
        advance(now);
        long cost = charge.units();
        long smallest = smallest();
        if (smallest == 0) {
            return new Earliest(holdUntil > now ? holdUntil : now, null, false, false);
        }
        if (cost > smallest) {
            return new Earliest(Long.MAX_VALUE, null, false, false);
        }
        long reserve = reserve(charge, now, smallest);
        long at = holdUntil > now ? holdUntil : now;
        Key by = null;
        boolean answers = false;
        boolean renewal = false;
        // the reserve held that is not paid ahead: what was paid ahead is in the count already
        long open = held - prepaid;
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            if (count.units == 0) {
                continue;
            }
            long t = now;
            long room = count.units - count.window.spent(now) - open - reserve;
            if (room < cost) {
                if (open > 0 && room + open >= cost) {
                    answers = true;
                } else {
                    long freed = count.window.freedAt(now, cost - room);
                    t = freed == Long.MAX_VALUE ? count.window.endOf(now) : freed;
                }
            }
            if (count.allotted >= 0) {
                long allotted = now < allotUntil ? count.allotted : 0;
                long allotRoom = allotted - count.allotSpent - open - reserve;
                if (allotRoom < cost) {
                    if (open > 0 && allotRoom + open >= cost) {
                        answers = true;
                    } else {
                        renewal = true;
                    }
                }
            }
            if (count.sourceLeft >= 0) {
                long sourceRoom = count.sourceLeft - count.sourceSpent - held - reserve;
                if (sourceRoom < cost) {
                    if (held > 0 && sourceRoom + held >= cost) {
                        answers = true;
                    } else {
                        t = Math.max(t, count.sourceEnds);
                    }
                }
            }
            double tokens = tokens(count, now);
            long tokensNeeded = Math.min(cost, burst(count.units));
            if (tokens < tokensNeeded) {
                double millis = (tokensNeeded - tokens) * count.window.length().toMillis() / count.units;
                t = Math.max(t, now + (long) Math.ceil(millis));
            }
            if (t > at) {
                at = t;
                by = each.getKey();
            }
        }
        if (renewal && !answers && at <= now) {
            // only an allotment holds it back: the next renewal is asked for what it needs
            unitsWanted = true;
            need = Math.max(need, cost + reserve);
        }
        return new Earliest(at, by, answers, renewal && !answers);
    }

    /**
     * Spends an attempt's cost as it starts, in every budget kept, and holds its reserve.
     *
     * @param now    the time it starts
     * @param charge its cost
     * @return what it spent
     */
    Spend spend(long now, Charge charge) {
        advance(now);
        long cost = charge.units();
        long smallest = smallest();
        long reserved = smallest == 0 ? 0 : reserve(charge, now, smallest);
        for (Count count : budgets.values()) {
            count.window.add(now, cost);
            count.total += cost;
            if (count.allotted >= 0) {
                count.allotSpent += cost;
            }
            if (count.units > 0) {
                count.tokens = tokens(count, now) - cost;
            }
            if (count.sourceLeft >= 0) {
                count.sourceSpent += cost;
            }
        }
        held += reserved;
        Spend spend = new Spend(now, charge, reserved);
        if (shared && cost != 0) {
            unanswered.put(spend, cost);
        }
        return spend;
    }

    /**
     * Takes in what an attempt's answer adds: its reserve is let go, and the units are added to the bucket it started
     * in (units given back, below zero, are taken from it); a cost line that reads the answer learns the most one
     * answer of it adds.
     *
     * @param now   the time the answer is in
     * @param spend what the attempt spent
     * @param added the units the answer adds, or below zero for units given back
     */
    void answered(long now, Spend spend, long added) {
        advance(now);
        held = Math.max(0, held - spend.reserved());
        // what the answer adds within its reserve that was paid ahead is in a shared count already
        long covered = Math.min(prepaid, Math.clamp(added, 0, spend.reserved()));
        prepaid = Math.min(prepaid - covered, held);
        long net = added - covered;
        if (net != 0) {
            for (Count count : budgets.values()) {
                if (count.allotted >= 0) {
                    count.allotSpent += net;
                }
            }
        }
        if (added != 0) {
            for (Count count : budgets.values()) {
                count.window.add(spend.at(), net);
                count.total += Math.max(0, added);
                if (count.units > 0 && added > 0) {
                    // the rate clock takes what an answer adds; what one gives back it keeps, so it never runs ahead
                    count.tokens = tokens(count, now) - added;
                }
                if (count.sourceLeft >= 0 && added > 0) {
                    count.sourceSpent += added;
                }
            }
        }
        if (spend.charge().reads() && spend.charge().line() != null) {
            reserves.computeIfAbsent(spend.charge().line(), line -> new SlidingMax()).add(now, Math.max(0, added));
        }
        if (shared) {
            // its cost counts as answered now, unless a report already holds it, and what the answer adds with it;
            // units given back of a cost reported already stay counted, as the store keeps them
            Long cost = unanswered.remove(spend);
            long counted = (cost == null || reportedUnanswered.contains(spend) ? 0 : cost) + net;
            if (counted > 0) {
                answered(now, counted);
            }
        }
    }

    // units spent whose answers are in, by the last millisecond of their second
    private void answered(long now, long units) {
        answered.merge(Math.floorDiv(now, 1_000L) * 1_000L + 999, units, Long::sum);
        if (answered.size() > ANSWERED_KEPT) {
            Map.Entry<Long, Long> oldest = answered.pollFirstEntry();
            answered.merge(answered.firstKey(), oldest.getValue(), Long::sum);
        }
    }

    /**
     * Lets go of the reserve of an attempt given up without an answer; what it spent stays spent.
     *
     * @param spend what the attempt spent
     */
    void givenUp(Spend spend) {
        held = Math.max(0, held - spend.reserved());
        prepaid = Math.min(prepaid, held);
        // no answer says the source counted it: a word never counts it
        unanswered.remove(spend);
    }

    /**
     * Shares the budgets through allotments, or no longer: shared, a budget has no units to spend until a renewal
     * grants some; no longer shared, every budget holds its whole again.
     *
     * @param on whether they are shared
     */
    void share(boolean on) {
        shared = on;
        for (Count count : budgets.values()) {
            count.allotted = on ? 0 : -1;
            count.allotSpent = 0;
            if (!on) {
                // no lease of any instance holds a unit of it any more
                count.stored = 0;
                count.units = inForce(count);
            }
        }
        allotUntil = on ? NONE : Long.MAX_VALUE;
        prepaid = 0;
        unitsWanted = false;
        need = 0;
        heard = NONE;
        allottedAt = NONE;
        unanswered.clear();
        answered.clear();
        reportedUnanswered = Set.of();
        reportedAnswered = Collections.emptyNavigableMap();
    }

    /**
     * Whether the budgets are shared through allotments.
     *
     * @return {@code true} when they are
     */
    boolean shared() {
        return shared;
    }

    /**
     * Whether an allotment held an attempt back since the last renewal.
     *
     * @return {@code true} when one did
     */
    boolean unitsWanted() {
        return unitsWanted;
    }

    /**
     * What this instance reports of its budgets at a renewal of its lease on the host's units: for each budget kept,
     * what was spent since the last report (the reserve of the attempts in flight among it), what it held and wants,
     * and the source's word. Changes nothing: {@link #allot} takes the report in once the renewal is done.
     *
     * @param now the time
     * @return the report
     */
    Units units(long now) {
        advance(now);
        long open = Math.max(0, held - prepaid);
        List<Use> uses = new ArrayList<>();
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            if (count.allotSpent + open < 0) {
                // units given back after their cost was reported: the store never takes a unit back, and they must not
                // cancel what is spent later
                count.allotSpent = -open;
            }
            long spent = Math.max(0, count.allotSpent + open);
            long granted = Math.max(0, count.allotted);
            Long wants = unitsWanted || count.allotted <= 0 ? null : spent;
            // a word read since the last renewal, reported until a renewal takes it
            boolean said = count.sourceLeft >= 0 && count.counted != null && count.sourceAt >= allottedAt
                    && now < count.sourceEnds;
            uses.add(new Use(each.getKey(), count.declared, spent, granted, wants, need,
                    said ? new Word(count.sourceLeft, count.sourceAt, count.sourceEnds, count.counted) : null,
                    count.renewed));
        }
        reportedUnanswered = Collections.newSetFromMap(new IdentityHashMap<>());
        reportedUnanswered.addAll(unanswered.keySet());
        reportedAnswered = new TreeMap<>(answered);
        return new Units(uses, open, heard, reportedAnswered);
    }

    /**
     * Takes in a renewal of the lease on the host's units: what was reported is no longer this instance's to report
     * (the reserve in flight it reported is paid ahead), each budget's allotment is what was granted (none for one not
     * granted), the count of every instance takes the place of this instance's window, and a hold of the host holds.
     *
     * @param reported  what was reported
     * @param granted   the units granted, by the budget's window
     * @param counted   the units every instance spent that count, by the budget's window
     * @param inForce   the units of each budget in force on the host, by its window: the lowest any instance declares
     * @param holdUntil until when a hold stops every start, or {@link Long#MIN_VALUE}
     * @param until     until when the allotments hold (the lease's end), in milliseconds since the epoch
     * @param now       the time
     */
    void allot(Units reported, Map<Key, Long> granted, List<Kept> counted, Map<Key, Long> inForce, long holdUntil,
               long until, long now) {
        if (!shared) {
            return;
        }
        Map<Key, Long> spentNow = new HashMap<>();
        reported.uses().forEach(use -> spentNow.put(use.key(), use.spent()));
        Map<Key, Kept> counts = new HashMap<>();
        counted.forEach(kept -> counts.put(kept.key(), kept));
        for (Kept kept : counted) {
            budgets.computeIfAbsent(kept.key(), key -> new Count(new UnitWindow(key.window(), key.fixed())));
        }
        for (Key key : inForce.keySet()) {
            budgets.computeIfAbsent(key, k -> new Count(new UnitWindow(k.window(), k.fixed())));
        }
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            count.stored = inForce.getOrDefault(each.getKey(), 0L);
            long was = count.units;
            count.units = inForce(count);
            if (was == 0 && count.units > 0) {
                // a budget that another instance's text brings in force starts with a full rate clock
                count.tokens = (double) burst(count.units);
                count.tokensAt = now;
            }
            count.allotSpent += reported.open() - spentNow.getOrDefault(each.getKey(), reported.open());
            count.allotted = granted.getOrDefault(each.getKey(), 0L);
            count.window.clear();
            Kept kept = counts.get(each.getKey());
            if (kept != null) {
                count.window.restore(kept.buckets());
            }
            count.counted = count.window.buckets(now);
        }
        // what was reported is the store's: only what was spent or answered since stays to report
        reportedUnanswered.forEach(unanswered::remove);
        reportedAnswered.forEach((second, units) -> {
            Long at = answered.ceilingKey(second);
            if (at != null && answered.merge(at, -units, Long::sum) == 0) {
                answered.remove(at);
            }
        });
        reportedUnanswered = Set.of();
        reportedAnswered = Collections.emptyNavigableMap();
        allottedAt = now;
        prepaid = Math.min(held, prepaid + reported.open());
        allotUntil = until;
        unitsWanted = false;
        need = 0;
        // the store's hold in place of this instance's (an operator may have cleared it), and one read since the report
        if (heard == reported.holdUntil()) {
            heard = NONE;
        }
        long stored = holdUntil == NONE ? NONE : Math.min(holdUntil, plus(now, Math.min(longest(), LONGEST_HOLD)));
        this.holdUntil = Math.max(stored, heard);
        advance(now);
    }

    /**
     * Takes the source's word on a budget: what is left of it, and when it renews. What is left bounds what is spent
     * from now until it renews (or else until dc's window ends); when it renews, every unit spent before then is
     * free. A word on a budget the host does not have is ignored.
     *
     * @param now     the time the answer is in
     * @param key     the budget's window
     * @param left    what the source says is left, or {@code null}
     * @param renewal when the source says it renews, in milliseconds since the epoch, or {@code null}
     */
    void said(long now, Key key, Long left, Long renewal) {
        advance(now);
        Count count = budgets.get(key);
        if (count == null) {
            return;
        }
        boolean renews = renewal != null && renewal > now;
        if (renews) {
            count.renewsAt = renewal;
        }
        if (left != null) {
            count.sourceLeft = Math.max(0, left);
            count.sourceSpent = 0;
            count.sourceAt = now;
            count.sourceEnds = renews ? renewal : count.window.endOf(now);
        }
    }

    /**
     * Holds every start until a time: the source said, with a long {@code Retry-After}, that its budget is spent until
     * then. A hold lasts at most the longest window of the host's budgets, and never more than a day: a source whose
     * quota is spent longer than its window says what dc cannot use.
     *
     * @param until the time
     * @param now   the time now
     */
    void hold(long until, long now) {
        long bounded = Math.min(until, plus(now, Math.min(longest(), LONGEST_HOLD)));
        holdUntil = Math.max(holdUntil, bounded);
        if (shared && bounded > now) {
            heard = Math.max(heard, bounded);
        }
    }

    /**
     * Ends a hold in force now, as an operator clears a host's block.
     *
     * @param now the time
     * @return {@code true} when a hold was in force
     */
    boolean clearHold(long now) {
        boolean inForce = holdUntil > now;
        holdUntil = NONE;
        heard = NONE;
        return inForce;
    }

    /**
     * A time so many milliseconds after another, saturating: never past {@link Long#MAX_VALUE} or before
     * {@link Long#MIN_VALUE}.
     *
     * @param at     the time, in milliseconds
     * @param millis the milliseconds
     * @return the time
     */
    static long plus(long at, long millis) {
        long sum = at + millis;
        if (((at ^ sum) & (millis ^ sum)) < 0) {
            return millis > 0 ? Long.MAX_VALUE : Long.MIN_VALUE;
        }
        return sum;
    }

    /**
     * The milliseconds of a time since the epoch, saturating: a time past what a {@code long} holds is the most it
     * holds.
     *
     * @param instant the time
     * @return the milliseconds
     */
    static long millis(Instant instant) {
        try {
            return instant.toEpochMilli();
        } catch (ArithmeticException _) {
            return instant.isAfter(Instant.EPOCH) ? Long.MAX_VALUE : Long.MIN_VALUE;
        }
    }

    /**
     * The milliseconds of a duration, saturating.
     *
     * @param duration the duration, not negative
     * @return the milliseconds
     */
    static long millis(Duration duration) {
        try {
            return duration.toMillis();
        } catch (ArithmeticException _) {
            return Long.MAX_VALUE;
        }
    }

    /**
     * The reserve the attempts in flight hold.
     *
     * @return the units
     */
    long held() {
        return held;
    }

    /**
     * What each budget in force holds now.
     *
     * @param now the time
     * @return the budgets, in the order first seen
     */
    List<View> views(long now) {
        advance(now);
        List<View> views = new ArrayList<>();
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            if (count.units == 0) {
                continue;
            }
            long spent = count.window.spent(now);
            long renews = spent == 0 ? Long.MAX_VALUE : count.window.freedAt(now, 1);
            views.add(new View(each.getKey(), count.units, spent, held, Math.max(0, count.units - spent - held),
                    renews == Long.MAX_VALUE ? null : renews,
                    count.sourceLeft < 0 ? null : Math.max(0, count.sourceLeft - count.sourceSpent),
                    holdUntil > now ? holdUntil : null, count.total, allotmentOf(count, now)));
        }
        return views;
    }

    // this instance's allotment of a budget now, or null when the budgets are not shared; changes nothing
    private Allot allotmentOf(Count count, long now) {
        if (!shared || count.allotted < 0) {
            return null;
        }
        long open = Math.max(0, held - prepaid);
        long spent = Math.max(0, count.allotSpent + open);
        boolean granted = allottedAt != NONE;
        boolean live = granted && now < allotUntil;
        return new Allot(count.allotted, spent, live ? Math.max(0, count.allotted - spent) : 0,
                granted ? allottedAt : null, granted ? allotUntil : null);
    }

    /**
     * What a store keeps of the budgets: the units that count in each window, and the source's last word.
     *
     * @param now the time
     * @return the windows with units in them, or with a word of the source
     */
    List<Kept> kept(long now) {
        advance(now);
        List<Kept> kept = new ArrayList<>();
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            if (count.window.spent(now) > 0 || count.sourceLeft >= 0) {
                kept.add(new Kept(each.getKey(), count.window.buckets(now), count.sourceLeft, count.sourceAt,
                        count.sourceEnds));
            }
        }
        return kept;
    }

    /**
     * Until when a hold stops every start.
     *
     * @return the time, or {@link Long#MIN_VALUE} for none
     */
    long holdUntil() {
        return holdUntil;
    }

    /**
     * Takes back what a store kept: the units of each window, the source's word while it holds, and a hold.
     *
     * @param kept      the windows
     * @param holdUntil until when a hold stops every start, or {@link Long#MIN_VALUE}
     * @param now       the time
     */
    void restore(List<Kept> kept, long holdUntil, long now) {
        for (Kept one : kept) {
            Count count = budgets.computeIfAbsent(one.key(), key -> new Count(new UnitWindow(key.window(),
                    key.fixed())));
            count.window.restore(one.buckets());
            if (one.sourceLeft() >= 0 && one.sourceEnds() > now) {
                count.sourceLeft = one.sourceLeft();
                count.sourceSpent = 0;
                count.sourceAt = one.sourceAt();
                count.sourceEnds = one.sourceEnds();
            }
        }
        hold(holdUntil, now);
        advance(now);
    }

    // a renewal the source said that has come frees what was spent before it; a word that has ended holds no more
    private void advance(long now) {
        for (Count count : budgets.values()) {
            if (count.renewsAt != NONE && now >= count.renewsAt) {
                count.window.clear();
                count.renewed = count.renewsAt;
                count.renewsAt = NONE;
                count.sourceLeft = -1;
            }
            if (count.sourceLeft >= 0 && now >= count.sourceEnds) {
                count.sourceLeft = -1;
            }
        }
    }

    // the smallest budget in force, or 0 when none is
    private long smallest() {
        long smallest = 0;
        for (Count count : budgets.values()) {
            if (count.units > 0 && (smallest == 0 || count.units < smallest)) {
                smallest = count.units;
            }
        }
        return smallest;
    }

    // the reserve an attempt of a charge holds: the most one answer of its line added lately, at most what leaves its
    // cost room in the smallest budget
    private long reserve(Charge charge, long now, long smallest) {
        if (!charge.reads() || charge.line() == null) {
            return 0;
        }
        SlidingMax max = reserves.get(charge.line());
        long most = max == null ? 0 : max.max(now - longest());
        return Math.clamp(smallest - charge.units(), 0, Math.max(0, most));
    }

    // the longest window kept, in milliseconds
    private long longest() {
        long longest = 0;
        for (Key key : budgets.keySet()) {
            longest = Math.max(longest, key.window().toMillis());
        }
        return longest;
    }

    // the rate clock of a budget at a time
    private static double tokens(Count count, long now) {
        if (now > count.tokensAt) {
            double refill = (double) (now - count.tokensAt) * count.units / count.window.length().toMillis();
            count.tokens = Math.min((double) burst(count.units), count.tokens + refill);
            count.tokensAt = now;
        }
        return count.tokens;
    }

    /**
     * The burst of a budget: a sixtieth of it, rounded up.
     *
     * @param units the budget
     * @return the burst, at least 1
     */
    static long burst(long units) {
        return Math.max(1, Math.ceilDiv(units, BURST_SHARE));
    }

    // one budget's count: its window, its units in force (0 for none), its rate clock and the source's word
    private static final class Count {
        private final UnitWindow window;
        // the units in force: the lowest of declared and stored, whichever is above 0
        private long units;
        // the units a run of this instance declares (0 for none), and the lowest any instance declared at the last
        // renewal of the lease on the host's units (0 for none)
        private long declared;
        private long stored;
        private double tokens;
        private long tokensAt;
        private long sourceLeft = -1;
        private long sourceSpent;
        private long sourceAt;
        private long sourceEnds;
        private long renewsAt = NONE;
        private long renewed = NONE;
        private long total;
        // shared: the units of its allotment (-1 when not shared), what was spent of them since the last report, and
        // the count of every instance taken at the last renewal
        private long allotted = -1;
        private long allotSpent;
        private UnitWindow.Buckets counted;

        Count(UnitWindow window) {
            this.window = window;
        }
    }

    // the most of the amounts added since a time, kept as a decreasing line of the amounts that may still be the most
    private static final class SlidingMax {
        private final Deque<long[]> line = new ArrayDeque<>();

        void add(long at, long amount) {
            while (!line.isEmpty() && line.peekLast()[1] <= amount) {
                line.removeLast();
            }
            line.addLast(new long[]{at, amount});
        }

        long max(long since) {
            while (!line.isEmpty() && line.peekFirst()[0] <= since) {
                line.removeFirst();
            }
            return line.isEmpty() ? 0 : line.peekFirst()[1];
        }
    }
}
