package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * How instances of dc that share a store of host state share the budget of a host (Google's Doorman: leased shares of
 * a capacity): a pure function of the {@link Budget} a store keeps, what an instance reports, and the time. A store
 * applies it in one transaction ({@code HostStateStore.update}); it has no clock, no thread and no I/O of its own.
 * <p>
 * <b>The budget.</b> Its attempts at once are the strictest of: the ceiling a block left (the lowest seen, until
 * {@code data.collector.limits.forget} after the last block) and the {@code at most n at once} the tasks of each
 * instance holding a lease say of the host. Its spacing is the longest the tasks of any of them say
 * ({@code at most n per second}, a {@code crawl-delay}). When neither is bounded nothing is divided: each instance
 * holds the whole, and its own limiter learns how much the host takes, as each flow of TCP does. Else the budget is
 * divided into parts (its attempts at once, or a thousand when only its spacing is bounded) among the instances.
 * <p>
 * <b>Leases.</b> An instance renews its lease every {@code data.collector.limits.lease} ({@link #renew}); a lease
 * expires three lease periods after it was renewed, so the share of an instance that crashed returns to the others
 * then; one that stops gives its lease back ({@link #release}). A lease past its time counts for nothing, and is
 * dropped from the budget by the next renewal. Its time is written by the instance that renews it, on its own wall
 * clock, and read by the others on theirs: the instances that share a store need clocks kept in step (NTP), the
 * difference well under a lease period, or a lease ends early for one of them (its share is granted twice) or late
 * (a crashed instance's share returns late).
 * <p>
 * <b>Shares.</b> Each renewal divides the parts max-min fairly among the instances holding a lease, by what each
 * wants: one whose share held an attempt back wants as much as it gets, one that did not wants what it used in its
 * last lease, so an idle instance gives its unused share to the busy ones; parts left over go first to those that had
 * least before, then to the instance that renews, then by id, so two instances that want more than one part between
 * them take turns. The instance that renews is granted its fair part, but never more than the others' leases leave
 * free: the sum of the shares of the live leases never passes the budget. A lease holds what its instance still had
 * in use when that is more than it is granted (places in flight are never taken back), so a part given up is free for
 * the others once its places are. An instance whose fair part is held by another gets it when that one renews and
 * gives it up. The spacing of an instance is the budget's spacing divided by
 * its fraction of the parts; a share of no part holds its attempts until a later renewal grants one.
 * <p>
 * <b>Blocks and learning.</b> What an instance learned is written with its lease ({@link #merge}): its limit,
 * {@code ssthresh} and baseline in place of the budget's, the last report's, as they are (the shares govern how much
 * each instance sends; the limit kept is where a gate made from the budget starts, within its share); a block it met itself (not yet written) is written with the
 * budget's ceiling lowered to half of what the instances had in flight together when it came, the lowest ceiling
 * kept; a block of the budget is kept until its time or its clear ({@link #cleared}), whatever an instance that did
 * not meet it reports. Each instance takes the budget's block at its renewal, so a block met by one pauses the others
 * within one lease period.
 */
final class Leases {

    /**
     * The parts a budget is divided into when only its spacing is bounded.
     */
    static final int PER_MILLE = 1000;
    /**
     * A lease expires so many lease periods after it was renewed.
     */
    static final int EXPIRES_AFTER = 3;

    // a demand without a bound
    private static final long ALL = Long.MAX_VALUE;

    private Leases() {
    }

    /**
     * What an instance reports at a renewal.
     *
     * @param instance the instance
     * @param used     the most attempts it had in flight at once to the host since its last renewal
     * @param inFlight the attempts it has in flight now, which it starts no more of until the renewal is applied
     * @param wants    what it could use at once, or {@code null} when its share held an attempt back
     * @param atOnce   the strictest {@code at most n at once} its runs on the host declare, or {@code null}
     * @param spacing  the longest spacing its runs on the host declare, or {@code null}
     * @param learned  what its limiter learned of the host, on the wall clock, or {@code null} for nothing
     * @param newBlock whether {@code learned} holds a block the instance met itself that is not yet written
     */
    record Report(String instance, int used, int inFlight, Integer wants, Integer atOnce, Duration spacing, StoredHost learned,
                  boolean newBlock) {
    }

    /**
     * A renewal: the budget to keep, and the share of the instance that renewed.
     *
     * @param budget the budget
     * @param share  the share
     */
    record Renewed(Budget budget, Share share) {
    }

    /**
     * Renews the lease of an instance, or grants it its first: what it learned is merged into the budget's state, the
     * expired leases are dropped, and its share is granted.
     *
     * @param budget what the store keeps
     * @param report what the instance reports
     * @param now    the time
     * @param period the lease period
     * @param forget how long after its last block a ceiling holds
     * @return the budget to keep and the instance's share
     */
    static Renewed renew(Budget budget, Report report, Instant now, Duration period, Duration forget) {
        List<Lease> others = others(budget, report.instance(), now);
        int othersUsed = others.stream().mapToInt(Lease::used).sum();
        StoredHost state = merge(budget.state(), report.learned(), report.newBlock(), othersUsed, now, forget);
        Integer ceiling = ceilingInForce(state, now, forget);
        Integer atOnce = lowest(ceiling, report.atOnce());
        Duration spacing = report.spacing();
        for (Lease other : others) {
            atOnce = lowest(atOnce, other.atOnce());
            spacing = longest(spacing, other.spacing());
        }
        if (spacing != null && spacing.isZero()) {
            spacing = null;
        }
        int instances = others.size() + 1;
        Instant expires = later(now, Share.times(period, EXPIRES_AFTER));
        List<Lease> kept = new ArrayList<>(others);
        if (atOnce == null && spacing == null) {
            kept.add(new Lease(report.instance(), 0, 0, report.used(), report.wants(), report.atOnce(),
                    report.spacing(), expires));
            return new Renewed(new Budget(state, kept), new Share(false, null, null, instances, false));
        }
        boolean bounded = atOnce != null;
        int parts = bounded ? atOnce : PER_MILLE;
        int n = instances;
        long[] demands = new long[n];
        double[] before = new double[n];
        String[] ids = new String[n];
        for (int i = 0; i < others.size(); i++) {
            Lease other = others.get(i);
            demands[i] = demand(other.wants(), other.used(), bounded, parts);
            before[i] = fraction(other);
            ids[i] = other.instance();
        }
        int me = n - 1;
        demands[me] = demand(report.wants(), report.used(), bounded, parts);
        before[me] = budget.lease(report.instance()).map(Leases::fraction).orElse(0.0);
        ids[me] = report.instance();
        int[] fair = divide(parts, demands, before, ids, me);
        double taken = others.stream().mapToDouble(Leases::fraction).sum();
        int free = (int) Math.max(0, Math.floor((1 - taken) * parts + 1e-9));
        int share = Math.clamp(Math.min(fair[me], free), 0, parts);
        // the lease holds what the instance still had in use, when that is more than it is granted now: its places
        // are free for the others once it reported them given back
        int held = bounded ? Math.clamp(Math.max(share, report.inFlight()), 0, parts) : share;
        kept.add(new Lease(report.instance(), held, parts, report.used(), report.wants(), report.atOnce(),
                report.spacing(), expires));
        return new Renewed(new Budget(state, kept), share(share, parts, bounded, spacing, instances));
    }

    /**
     * Gives the lease of an instance back: what it learned is merged into the budget's state, and its lease, and the
     * expired leases, are dropped.
     *
     * @param budget  what the store keeps
     * @param report  what the instance reports last
     * @param now     the time
     * @param forget  how long after its last block a ceiling holds
     * @return the budget to keep
     */
    static Budget release(Budget budget, Report report, Instant now, Duration forget) {
        List<Lease> others = others(budget, report.instance(), now);
        StoredHost state = merge(budget.state(), report.learned(), report.newBlock(),
                others.stream().mapToInt(Lease::used).sum(), now, forget);
        return new Budget(state, others);
    }

    /**
     * Ends the block in force of a budget now, as an operator clears it: the instances clear it at their next renewal.
     *
     * @param budget what the store keeps
     * @param now    the time
     * @return the budget to keep
     */
    static Budget cleared(Budget budget, Instant now) {
        StoredHost state = budget.state();
        if (state == null || !state.blockedAt(now)) {
            return budget;
        }
        return new Budget(state.withoutBlock().writtenAt(now), budget.leases());
    }

    /**
     * What an instance learned, merged into what the budget keeps: the instance's limit, {@code ssthresh} and
     * baseline (its baseline, when it measured one), taken from the last report as they are, since the shares, not
     * these, govern how much each instance sends; a block the instance met itself, written as the later of it and
     * the budget's, the budget's ceiling then lowered to half of what the instances had in flight together (the
     * instance's limit at the block, twice the ceiling it set itself, and what the others used), never raised; the
     * latest time the host blocked dc; written now.
     *
     * @param kept       what the budget keeps, or {@code null}
     * @param learned    what the instance learned, or {@code null}
     * @param newBlock   whether {@code learned} holds a block the instance met itself that is not yet written
     * @param othersUsed what the other instances used at once in their last leases, together
     * @param now        the time
     * @param forget     how long after its last block a ceiling holds
     * @return the state to keep, or {@code null} when there is none
     */
    static StoredHost merge(StoredHost kept, StoredHost learned, boolean newBlock, int othersUsed, Instant now,
                            Duration forget) {
        if (learned == null) {
            return kept;
        }
        Integer ceiling = ceilingInForce(kept, now, forget);
        StoredHost.Block block = kept != null && kept.blockedAt(now) ? kept.block() : null;
        Instant lastBlock = kept == null ? learned.lastBlock() : latest(kept.lastBlock(), learned.lastBlock());
        if (newBlock && learned.blockedAt(now)) {
            long together = 2L * (learned.ceiling() == null ? 1 : learned.ceiling()) + othersUsed;
            int atBlock = Math.clamp(together / 2, 1, Integer.MAX_VALUE);
            ceiling = lowest(ceiling, atBlock);
            block = later(block, learned.block());
        }
        Duration baseline = learned.baseline() != null || kept == null ? learned.baseline() : kept.baseline();
        int blocks = Math.max(kept == null ? 0 : kept.blocks(), learned.blocks());
        return new StoredHost(learned.limit(), learned.ssthresh(), ceiling, baseline, block, blocks, lastBlock, now);
    }

    /**
     * The ceiling of a state that holds: while its block is in force, and until the forget time after its last block.
     *
     * @param state  the state, or {@code null}
     * @param now    the time
     * @param forget how long after its last block a ceiling holds
     * @return the ceiling, or {@code null} for none
     */
    static Integer ceilingInForce(StoredHost state, Instant now, Duration forget) {
        if (state == null || state.ceiling() == null) {
            return null;
        }
        if (state.blockedAt(now)) {
            return state.ceiling();
        }
        Instant since;
        try {
            since = now.minus(forget);
        } catch (DateTimeException | ArithmeticException _) {
            since = Instant.MIN;
        }
        return state.lastBlock() != null && state.lastBlock().isAfter(since) ? state.ceiling() : null;
    }

    /**
     * Divides parts max-min fairly by demand: each in turn gets an equal part of what is left, never more than it
     * wants; parts too few for one each go to those that had least before, then to the one that renews, then by id.
     *
     * @param parts   the parts
     * @param demands what each wants, {@link Long#MAX_VALUE} for as much as it gets
     * @param before  what each had before, as a fraction
     * @param ids     the id of each
     * @param renewer the one that renews
     * @return the parts of each
     */
    static int[] divide(int parts, long[] demands, double[] before, String[] ids, int renewer) {
        int n = demands.length;
        int[] given = new int[n];
        int left = parts;
        List<Integer> open = open(given, demands);
        while (left > 0 && !open.isEmpty()) {
            int each = left / open.size();
            if (each == 0) {
                // fewer parts are left than want more: one each, to those that had the least before, then the
                // renewer, then by id
                open.sort(Comparator.<Integer>comparingDouble(i -> before[i])
                        .thenComparing(i -> i == renewer ? 0 : 1)
                        .thenComparing(i -> ids[i]));
                for (int k = 0; k < left; k++) {
                    given[open.get(k)]++;
                }
                left = 0;
            } else {
                for (int i : open) {
                    int add = (int) Math.min(each, demands[i] - given[i]);
                    given[i] += add;
                    left -= add;
                }
                open = open(given, demands);
            }
        }
        return given;
    }

    // the indexes of those given less than they want
    private static List<Integer> open(int[] given, long[] demands) {
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < demands.length; i++) {
            if (given[i] < demands[i]) {
                open.add(i);
            }
        }
        return open;
    }

    // the leases of the other instances that still count
    private static List<Lease> others(Budget budget, String instance, Instant now) {
        return budget.leases().stream()
                .filter(lease -> !lease.instance().equals(instance) && lease.liveAt(now))
                .toList();
    }

    // what an instance wants, in parts: as much as it gets when its share held it back (or it is new); else what it
    // used; when only the spacing is divided, as much as it gets when it used the host at all, else nothing
    private static long demand(Integer wants, int used, boolean bounded, int parts) {
        if (wants == null) {
            return ALL;
        }
        if (!bounded) {
            return used > 0 ? ALL : 0;
        }
        return Math.min(wants, parts);
    }

    // the fraction of its budget a lease holds: the whole when nothing was divided
    private static double fraction(Lease lease) {
        return lease.parts() == 0 ? 1 : (double) lease.share() / lease.parts();
    }

    // the share of an instance granted so many parts
    private static Share share(int share, int parts, boolean bounded, Duration spacing, int instances) {
        if (share == 0) {
            return new Share(true, null, null, instances, false);
        }
        Duration mine = spacing == null ? null : Share.times(spacing, parts).dividedBy(share);
        return new Share(false, bounded ? share : null, mine, instances, false);
    }

    private static Integer lowest(Integer one, Integer other) {
        if (one == null) {
            return other;
        }
        return other == null ? one : Math.min(one, other);
    }

    private static Duration longest(Duration one, Duration other) {
        if (one == null) {
            return other;
        }
        return other == null || one.compareTo(other) >= 0 ? one : other;
    }

    private static Instant latest(Instant one, Instant other) {
        if (one == null) {
            return other;
        }
        return other == null || one.isAfter(other) ? one : other;
    }

    private static Instant later(Instant now, Duration distance) {
        // never past the last time a store keeps in milliseconds
        Instant last = Instant.ofEpochMilli(Long.MAX_VALUE);
        try {
            Instant later = now.plus(distance);
            return later.isAfter(last) ? last : later;
        } catch (DateTimeException | ArithmeticException _) {
            return last;
        }
    }

    // the block that lasts longer, counted as the more of the two
    private static StoredHost.Block later(StoredHost.Block one, StoredHost.Block other) {
        if (one == null) {
            return other;
        }
        if (other == null) {
            return one;
        }
        StoredHost.Block longer = other.until().isAfter(one.until()) ? other : one;
        return new StoredHost.Block(longer.until(), longer.why(), longer.reason(),
                Math.max(one.count(), other.count()));
    }
}
