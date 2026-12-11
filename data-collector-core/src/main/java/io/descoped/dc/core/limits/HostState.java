package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.List;

/**
 * What the limiter holds for one host now, as the health and the metrics show it: no URL, no header, no body. A host
 * the limiter has no gate for but a store of host state keeps is shown as kept: its limit, ceiling and block, nothing
 * in flight, no run.
 *
 * @param host     the host, in lower case
 * @param limit    the most attempts in flight at once
 * @param inFlight the attempts in flight
 * @param waiting  the attempts waiting for a place or a start time
 * @param spacing  the time between two starts
 * @param pause    how long the host is still paused; zero when it is not
 * @param block    the block in force, or {@code null}
 * @param runs     the runs that use the host
 * @param ended    those of them whose work on the host its blocks ended: each of their attempts there fails at once
 * @param ceiling  the most at once a block left, until it rises again ({@code data.collector.limits.forget}), or
 *                 {@code null} for none
 * @param stored    whether this is what a store keeps of a host the limiter has no gate for in memory
 * @param share     this instance's share of the host's budget at once, when instances of dc share a store of host
 *                  state: {@code 0} while it holds no part, or {@code null} when it holds the whole (or the share
 *                  divides only the spacing)
 * @param instances the instances of dc that hold a lease on the host's budget, this one included; 1 when it is alone
 * @param fallback  whether this instance could not renew its lease and holds the safe share (one at once)
 * @param budgets   the budgets of the host the runs on it declare now, in the order first seen
 * @param shared    how the host's budgets are shared when the store is shared by instances of dc, else {@code null}
 */
public record HostState(String host, int limit, int inFlight, int waiting, Duration spacing, Duration pause,
                        BlockState block, int runs, int ended, Integer ceiling, boolean stored, Integer share,
                        int instances, boolean fallback, List<BudgetState> budgets, Shared shared) {

    /**
     * Checks the state.
     *
     * @throws NullPointerException when the budgets are {@code null}
     */
    public HostState {
        budgets = List.copyOf(budgets);
    }

    /**
     * A budget of the host now.
     *
     * @param window     its window
     * @param fixed      whether its windows are fixed from midnight UTC
     * @param units      its units
     * @param spent      the units that count in its window now
     * @param left       what is left: the units, less what was spent and what the attempts in flight hold back
     * @param renewsIn   how long until units of it come free next, or {@code null} when none is spent
     * @param sourceLeft what the source last said is left, less what was spent since, or {@code null}
     * @param heldFor    how long a hold still stops every start (a long {@code Retry-After}), or {@code null}
     * @param total      the units spent of it since the limiter took the host in, which only grows
     * @param allotment  this instance's allotment of it, when the store is shared, else {@code null}
     * @param kept       what the store keeps of it (the count and the others' allotments), when the store is shared and
     *                   was read for the host, else {@code null}
     */
    public record BudgetState(Duration window, boolean fixed, long units, long spent, long left, Duration renewsIn,
                              Long sourceLeft, Duration heldFor, long total, Allotment allotment, Kept kept) {
    }

    /**
     * The units of a budget that this instance may spend until its lease on the host's units ends.
     *
     * @param granted   the units the last renewal granted, 0 before the first
     * @param spent     the units spent of them since (what the attempts in flight hold included)
     * @param left      the units an attempt may still start on: 0 once the lease ended
     * @param renewedAgo how long ago the last renewal granted them, or {@code null} before the first
     * @param expiresIn how long until they end unless the lease is renewed (zero once ended), or {@code null} before
     *                  the first renewal
     */
    public record Allotment(long granted, long spent, long left, Duration renewedAgo, Duration expiresIn) {
    }

    /**
     * What a shared store keeps of one budget's window, read without changing it.
     *
     * @param counted       the units every instance spent that count in the window (before the allotments)
     * @param ended         the units of allotments whose lease ended and is not yet counted as spent: the next renewal
     *                      of any instance counts them
     * @param others        the live allotments of other instances
     * @param othersGranted the units those allotments hold together
     * @param unallotted    the units neither counted nor held by a live allotment (this instance's included) nor in
     *                      {@code ended}: what a renewal may still grant, before the rate cap
     */
    public record Kept(long counted, long ended, int others, long othersGranted, long unallotted) {
    }

    /**
     * How the budgets of a host are shared through a shared store of host state.
     *
     * @param egress the egress of this instance ({@code data.collector.limits.egress}), or empty
     * @param read   whether the store was read for the host: {@code true} when it was and the answer is what it
     *               keeps, {@code false} when it could not be read (only what this instance holds is shown),
     *               {@code null} when it was not asked
     */
    public record Shared(String egress, Boolean read) {
    }

    /**
     * A block in force.
     *
     * @param why    what the block was told by: {@code BLOCKED} (a challenge or a stub page) or {@code REFUSED}
     *               (refusals in a window)
     * @param endsIn how long until its cool-down ends
     * @param count  the how many-th block of the host
     */
    public record BlockState(String why, Duration endsIn, int count) {
    }
}
