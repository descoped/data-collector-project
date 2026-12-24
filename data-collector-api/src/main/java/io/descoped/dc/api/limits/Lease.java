package io.descoped.dc.api.limits;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * One instance's lease on the budget of a host, as a {@link HostStateStore} keeps it: the share of the budget the
 * instance was granted, what it reported, and when the lease expires. A store keeps a lease as it is given; what a
 * share is, when a lease counts and how a budget is divided are the host limiter's (dc's core), never a store's.
 * Nothing of a request is in it: no URL, no header, no body.
 *
 * @param instance   the instance that holds it: an id dc gives each registry of host limiters when it starts, never a
 *                   host name or an address
 * @param share      the parts of the budget the instance holds (those granted, or those it still had in use when that
 *                   is more), 0 or more, at most {@code parts}; 0 when {@code parts} is 0
 * @param parts      the parts the budget was divided into when the share was granted: the most requests at once of the
 *                   host across the instances, or a thousand when only a rate is divided; 0 when nothing was divided
 *                   (the instance holds the whole budget)
 * @param used       the most requests the instance had in flight at once to the host in its last lease
 * @param wants      the requests at once the instance could use, or {@code null} when it could use more than it was
 *                   granted (an attempt waited for a place its share held back)
 * @param atOnce     the strictest {@code at most n at once} the instance's tasks say of the host, or {@code null} for none
 * @param spacing    the longest spacing between two starts the instance's tasks say of the host ({@code at most n per
 *                   second}, a {@code crawl-delay}), or {@code null} for none
 * @param expires    when the lease ends unless it is renewed
 * @param allotments on a host's units key ({@code units <host>}), the units of each budget of the host the instance
 *                   may spend while the lease holds, one per window; empty on a budget key
 */
public record Lease(String instance, int share, int parts, int used, Integer wants, Integer atOnce, Duration spacing,
                    Instant expires, List<Allotment> allotments) {

    /**
     * The longest id of an instance.
     */
    public static final int INSTANCE_LENGTH = 64;

    /**
     * Checks the lease.
     *
     * @throws NullPointerException     when the instance, the expiry or the allotments are {@code null}
     * @throws IllegalArgumentException when the instance is blank or longer than {@value #INSTANCE_LENGTH}, a number is
     *                                  negative, the share is above its parts, a cap at once is under 1, the
     *                                  spacing is negative, or two allotments are of one window
     */
    public Lease {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(expires, "expires");
        allotments = List.copyOf(allotments);
        if (allotments.stream().map(one -> one.window() + "/" + one.fixed()).distinct().count()
                != allotments.size()) {
            throw new IllegalArgumentException("Two allotments of the same window");
        }
        if (instance.isBlank() || instance.length() > INSTANCE_LENGTH) {
            throw new IllegalArgumentException("An instance id is 1 to " + INSTANCE_LENGTH + " characters");
        }
        if (share < 0 || parts < 0 || used < 0 || (wants != null && wants < 0)) {
            throw new IllegalArgumentException("A lease's numbers are not negative");
        }
        if (share > parts) {
            throw new IllegalArgumentException("A share of " + share + " is above its " + parts + " parts");
        }
        if (atOnce != null && atOnce < 1) {
            throw new IllegalArgumentException("A lease's concurrency limit is at least 1, not " + atOnce);
        }
        if (spacing != null && spacing.isNegative()) {
            throw new IllegalArgumentException("A lease's minimum interval is not negative: " + spacing);
        }
    }

    /**
     * Whether the lease still counts at a time.
     *
     * @param now the time
     * @return {@code true} when it expires after it
     */
    public boolean liveAt(Instant now) {
        return expires.isAfter(now);
    }
}
