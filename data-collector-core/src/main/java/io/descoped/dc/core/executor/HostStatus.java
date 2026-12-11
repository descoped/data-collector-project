package io.descoped.dc.core.executor;

import java.util.List;

/**
 * What the host limiter holds for a host, by its name alone: no URL, no header and no body. A dry run gives it for the
 * host of its request ({@link DryRun.HostLimitsPreview#state()}), and the server shows it ({@code GET /limits}, the
 * health section {@code host-limits}).
 *
 * @param host          the host's name
 * @param limit         the most requests at once
 * @param inFlight      the requests in flight
 * @param waiting       the requests waiting for a place or a start time
 * @param spacingMillis the time between two starts, in milliseconds
 * @param pauseMillis   how long the host is still paused, in milliseconds; 0 when it is not
 * @param block         the block in force, or {@code null}
 * @param tasks         the runs that use the host
 * @param tasksEnded    those of them whose work on the host its blocks ended
 *                      ({@code data.collector.limits.blocks-per-run}): every request of theirs to it fails at once
 * @param ceiling       the most requests at once a block left, until it rises again
 *                      ({@code data.collector.limits.forget}), or {@code null} for none
 * @param stored        whether this is what the store of host state keeps of a host the limiter has no gate for in
 *                      memory: nothing in flight, no task
 * @param share         this instance's share of the host's requests at once, when instances of dc share a store of
 *                      host state: {@code 0} while it holds no part, {@code null} when it holds the whole (or only
 *                      the rate is divided)
 * @param instances     the instances of dc that hold a lease on the host's budget, this one included (1 alone; 0
 *                      for a host only stored)
 * @param fallback      whether this instance could not renew its lease and holds the safe share, one at once
 * @param budgets       the budgets of units the tasks on the host declare now ({@code budget n per window})
 * @param sharing       how the host's budgets are shared when the store of host state is shared by instances of dc,
 *                      or {@code null} when it is not (then this instance holds each budget whole)
 */
public record HostStatus(String host, int limit, int inFlight, int waiting, long spacingMillis, long pauseMillis,
                         Block block, int tasks, int tasksEnded, Integer ceiling, boolean stored, Integer share,
                         int instances, boolean fallback, List<Budget> budgets, Sharing sharing) {

    /**
     * Checks the status.
     *
     * @throws NullPointerException when the budgets are {@code null}
     */
    public HostStatus {
        budgets = List.copyOf(budgets);
    }

    /**
     * A budget of the host now.
     *
     * @param window         its window, as a text writes it: {@code 1h}
     * @param fixed          whether its windows are fixed from midnight UTC
     * @param units          its units
     * @param spent          the units that count in its window now
     * @param left           what is left: the units, less what was spent and what the requests in flight hold back
     * @param renewsInMillis how long until units of it come free next, in milliseconds, or {@code null} when none is
     *                       spent
     * @param sourceLeft     what the source last said is left, less what was spent since, or {@code null}
     * @param heldForMillis  how long a hold (a long {@code Retry-After}) still stops every request, in milliseconds,
     *                       or {@code null}
     * @param allotment      this instance's allotment of the budget when the store is shared, else {@code null}
     * @param store          what the store keeps of the budget when it is shared and was read for the host, else
     *                       {@code null}
     */
    public record Budget(String window, boolean fixed, long units, long spent, long left, Long renewsInMillis,
                         Long sourceLeft, Long heldForMillis, Allotment allotment, Store store) {
    }

    /**
     * The units of a budget that this instance may spend until its lease on the host's units ends: what a shared
     * store granted it. When none is left, an attempt waits for the next renewal.
     *
     * @param granted         the units the last renewal granted, 0 before the first
     * @param spent           the units spent of them since (what the requests in flight hold included)
     * @param left            the units a request may still start on: 0 when they are spent or the lease ended
     * @param renewedAgoMillis how long ago the last renewal granted them, in milliseconds, or {@code null} before the
     *                        first
     * @param expiresInMillis how long until they end unless the lease is renewed, in milliseconds (0 once ended), or
     *                        {@code null} before the first renewal
     */
    public record Allotment(long granted, long spent, long left, Long renewedAgoMillis, Long expiresInMillis) {
    }

    /**
     * What a shared store of host state keeps of one budget's window, read without changing it.
     *
     * @param counted       the units every instance spent that count in the window, before the allotments
     * @param ended         the units of allotments whose lease ended: the next renewal of any instance counts them as
     *                      spent
     * @param others        the live allotments of the other instances
     * @param othersGranted the units those allotments hold together
     * @param unallotted    the units neither counted nor held by a live allotment (this instance's included) nor in
     *                      {@code ended}: what a renewal may still grant, before the cap of its rate
     */
    public record Store(long counted, long ended, int others, long othersGranted, long unallotted) {
    }

    /**
     * How the budgets of a host are shared through a shared store of host state.
     *
     * @param egress the egress of this instance ({@code data.collector.limits.egress}), or empty for none
     * @param read   {@code true} when the store was read for the host and each budget's {@link Budget#store()} is what
     *               it keeps; {@code false} when it could not be read (only what this instance holds is shown);
     *               {@code null} when it was not read: the listing of the health, or a host with no budget in force
     */
    public record Sharing(String egress, Boolean read) {
    }

    /**
     * A block in force.
     *
     * @param why          what it was told by: {@code BLOCKED} (a challenge or a stub page) or {@code REFUSED}
     * @param endsInMillis how long until its cool-down ends, in milliseconds
     * @param count        the how many-th block of the host
     */
    public record Block(String why, long endsInMillis, int count) {
    }
}
