package io.descoped.dc.core.limits;

import java.time.Duration;

/**
 * This instance's share of a host's budget, which instances of dc that use one shared store of host state divide
 * among them ({@link Leases}): a cap of the host at its gate, as the caps of the runs on it are. An instance alone, or
 * one whose store is not shared, holds the whole budget.
 *
 * @param hold      whether the share is nothing for now: no attempt starts until a renewal grants a part
 * @param atOnce    the most attempts at once of this instance, or {@code null} when the share does not cap them
 * @param spacing   the least time between two starts of this instance, or {@code null} when the share does not space
 *                  them
 * @param instances the instances that hold a lease on the budget, this one included; 1 when it holds the whole
 * @param fallback  whether this is the safe share of an instance that could not renew its lease
 */
record Share(boolean hold, Integer atOnce, Duration spacing, int instances, boolean fallback) {

    /**
     * The whole budget: no cap.
     */
    static final Share WHOLE = new Share(false, null, null, 1, false);

    /**
     * The safe share of an instance whose store cannot be reached: one attempt at once, and the spacing of the caps
     * of its runs as if the instances it last saw used it together, so the instances that fell back press the host no
     * harder together than the caps allow. A share that was a hold stays one: an instance that held no part of the
     * host's at once cap is never raised to one by an outage.
     *
     * @param declared  the longest spacing the runs on the host declare, or {@code null} for none
     * @param instances the instances last seen, 1 or more
     * @param from      the share the instance held
     * @return the share
     */
    static Share fallback(Duration declared, int instances, Share from) {
        int seen = Math.max(1, instances);
        if (from.hold()) {
            return new Share(true, null, null, seen, true);
        }
        Duration spacing = declared == null || declared.isZero() ? null : times(declared, seen);
        if (from.spacing() != null && (spacing == null || from.spacing().compareTo(spacing) > 0)) {
            spacing = from.spacing();
        }
        return new Share(false, 1, spacing, seen, true);
    }

    /**
     * Caps within this share: the lower at once and the longer spacing.
     *
     * @param caps the caps of the runs on the host
     * @return the caps
     */
    Caps capped(Caps caps) {
        if (hold || (atOnce == null && spacing == null)) {
            return caps;
        }
        Integer most;
        if (atOnce == null) {
            most = caps.atOnce();
        } else if (caps.atOnce() == null) {
            most = atOnce;
        } else {
            most = Math.min(caps.atOnce(), atOnce);
        }
        Duration least;
        if (spacing == null) {
            least = caps.minSpacing();
        } else if (caps.minSpacing() == null) {
            least = spacing;
        } else {
            least = caps.minSpacing().compareTo(spacing) >= 0 ? caps.minSpacing() : spacing;
        }
        return new Caps(most, least, caps.crawlDelay(), caps.ceiling());
    }

    // a duration so many times over, at most about 100 years
    static Duration times(Duration duration, long times) {
        try {
            return duration.multipliedBy(times);
        } catch (ArithmeticException _) {
            return Duration.ofDays(36_500);
        }
    }
}
