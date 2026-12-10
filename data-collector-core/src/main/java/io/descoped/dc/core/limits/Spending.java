package io.descoped.dc.core.limits;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
    // the reserve the attempts in flight hold
    private long held;
    private long holdUntil = NONE;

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
     */
    record Earliest(long at, Key by, boolean answers) {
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
     */
    record View(Key key, long units, long spent, long reserved, long left, Long renews, Long sourceLeft,
                Long holdUntil, long total) {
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
            long declared = units.getOrDefault(each.getKey(), 0L);
            if (count.units == 0 && declared > 0) {
                // a budget that comes in force starts with a full rate clock
                count.tokens = burst(declared);
                count.tokensAt = now;
            }
            count.units = Math.max(0, declared);
        }
    }

    /**
     * Whether a budget is in force on the host.
     *
     * @return {@code true} when a run declares one
     */
    boolean budgeted() {
        return budgets.values().stream().anyMatch(count -> count.units > 0);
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
            return new Earliest(holdUntil > now ? holdUntil : now, null, false);
        }
        if (cost > smallest) {
            return new Earliest(Long.MAX_VALUE, null, false);
        }
        long reserve = reserve(charge, now, smallest);
        long at = holdUntil > now ? holdUntil : now;
        Key by = null;
        boolean answers = false;
        for (Map.Entry<Key, Count> each : budgets.entrySet()) {
            Count count = each.getValue();
            if (count.units == 0) {
                continue;
            }
            long t = now;
            long room = count.units - count.window.spent(now) - held - reserve;
            if (room < cost) {
                if (held > 0 && room + held >= cost) {
                    answers = true;
                } else {
                    long freed = count.window.freedAt(now, cost - room);
                    t = freed == Long.MAX_VALUE ? count.window.endOf(now) : freed;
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
            long need = Math.min(cost, burst(count.units));
            if (tokens < need) {
                double millis = (need - tokens) * count.window.length().toMillis() / count.units;
                t = Math.max(t, now + (long) Math.ceil(millis));
            }
            if (t > at) {
                at = t;
                by = each.getKey();
            }
        }
        return new Earliest(at, by, answers);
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
            if (count.units > 0) {
                count.tokens = tokens(count, now) - cost;
            }
            if (count.sourceLeft >= 0) {
                count.sourceSpent += cost;
            }
        }
        held += reserved;
        return new Spend(now, charge, reserved);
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
        if (added != 0) {
            for (Count count : budgets.values()) {
                count.window.add(spend.at(), added);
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
    }

    /**
     * Lets go of the reserve of an attempt given up without an answer; what it spent stays spent.
     *
     * @param spend what the attempt spent
     */
    void givenUp(Spend spend) {
        held = Math.max(0, held - spend.reserved());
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
        holdUntil = Math.max(holdUntil, Math.min(until, plus(now, Math.min(longest(), LONGEST_HOLD))));
    }

    /**
     * Ends a hold in force now, as an operator clears a host's block.
     *
     * @param now the time
     * @return {@code true} when a hold was in force
     */
    boolean clearHold(long now) {
        boolean held = holdUntil > now;
        holdUntil = NONE;
        return held;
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
                    holdUntil > now ? holdUntil : null, count.total));
        }
        return views;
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
        return Math.max(0, Math.min(most, smallest - charge.units()));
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
            count.tokens = Math.min(burst(count.units), count.tokens + refill);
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
        private long units;
        private double tokens;
        private long tokensAt;
        private long sourceLeft = -1;
        private long sourceSpent;
        private long sourceAt;
        private long sourceEnds;
        private long renewsAt = NONE;
        private long total;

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
