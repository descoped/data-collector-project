package io.descoped.dc.core.limits;

import java.util.Objects;
import java.util.Set;

/**
 * How a host speaks, as a text says it ({@code busy when status}, {@code blocked when status},
 * {@code blocked when body under}): what {@link Outcomes} reads in the answers of the host to the requests of that
 * text's run, besides what dc reads in every answer. The signals of one run decide how its own answers are read; what
 * they cause (a cut, a pause, a block) is the host's. The size is never read in the answer of a login's request, which
 * carries its own lines alone ({@link #ofALogin()}), nor in an answer without a body (204, 205).
 *
 * @param busy              the statuses that say "slow down", besides 429 and 503
 * @param blocked           the statuses that say the host blocked dc
 * @param blockedUnderBytes the size in bytes under which a 2xx answer is a block page; 0 for none
 */
public record Signals(Set<Integer> busy, Set<Integer> blocked, long blockedUnderBytes) {

    /**
     * No signals besides dc's own.
     */
    public static final Signals NONE = new Signals(Set.of(), Set.of(), 0);

    /**
     * Checks the signals, with unmodifiable copies of the statuses.
     *
     * @param busy              the statuses that say "slow down"
     * @param blocked           the statuses that say dc is blocked
     * @param blockedUnderBytes the size under which an answer is a block page, or 0
     * @throws NullPointerException     when a set is {@code null}
     * @throws IllegalArgumentException when the size is negative
     */
    public Signals {
        busy = Set.copyOf(Objects.requireNonNull(busy, "busy"));
        blocked = Set.copyOf(Objects.requireNonNull(blocked, "blocked"));
        if (blockedUnderBytes < 0) {
            throw new IllegalArgumentException("The size of a block page is not negative: " + blockedUnderBytes);
        }
    }

    /**
     * The signals a login's request is read with: the statuses alone. A login carries its own lines alone, and its
     * answer (a token) is short content, never a block page by its size.
     *
     * @return the signals without the size
     */
    public Signals ofALogin() {
        return blockedUnderBytes == 0 ? this : new Signals(busy, blocked, 0);
    }
}
