package io.descoped.dc.api.limits;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What dc keeps of one host between runs and restarts: what the host limiter learned of it and a block in force. The
 * host's name is the key it is kept under; nothing else of a request is in it (no URL, no header, no body), and
 * nothing of a run (no count in flight, no window, no waiter, no run).
 *
 * @param limit     the most attempts at once when it was written, at least 1
 * @param ssthresh  where slow start ended (the limit at the last cut), or {@code null} when it has not ended
 * @param ceiling   the most attempts at once a block left (half the limit at the block), or {@code null} for none; it
 *                  rises again after {@code data.collector.limits.forget} without a block
 * @param baseline  the host's own latency (the lowest median of a window), or {@code null} when none was measured
 * @param block     the block in force when it was written, or {@code null}
 * @param blocks    the blocks of the host so far (that dc remembers), 0 or more: the next block is the one after them,
 *                  also after a restart and after the block in force ended
 * @param lastBlock when the host last blocked dc, or {@code null} when it never did (that dc remembers)
 * @param written   when it was written
 * @param spent     the units spent of each budget of the host that still count, and the source's word on them
 * @param holdUntil until when the host's budgets are held (a {@code Retry-After} past the longest pause from a host
 *                  with a budget), or {@code null}
 */
public record StoredHost(int limit, Integer ssthresh, Integer ceiling, Duration baseline, Block block, int blocks,
                         Instant lastBlock, Instant written, List<Spent> spent, Instant holdUntil) {

    // a hold keeps a state at most this long past when it was written
    private static final Duration HOLD_KEPT = Duration.ofDays(1);

    /**
     * Checks the state.
     *
     * @throws NullPointerException     when the time written or the units spent are {@code null}
     * @throws IllegalArgumentException when a number is under 1 (the blocks under 0) or the baseline is negative
     */
    public StoredHost {
        Objects.requireNonNull(written, "written");
        spent = List.copyOf(spent);
        if (limit < 1) {
            throw new IllegalArgumentException("A stored limit is at least 1, not " + limit);
        }
        if (ssthresh != null && ssthresh < 1) {
            throw new IllegalArgumentException("A stored ssthresh is at least 1, not " + ssthresh);
        }
        if (ceiling != null && ceiling < 1) {
            throw new IllegalArgumentException("A stored ceiling is at least 1, not " + ceiling);
        }
        if (blocks < 0) {
            throw new IllegalArgumentException("The stored block count of a host is 0 or more, not " + blocks);
        }
        if (baseline != null && baseline.isNegative()) {
            throw new IllegalArgumentException("A stored baseline is not negative: " + baseline);
        }
    }

    /**
     * Until when this state is kept whatever its age, one rule for every store and for the limiter: the latest of when
     * its block ends, when the hold of its budgets ends (a hold keeps it at most a day past when it was written), and
     * for each budget when its last units spent stop counting (a fixed window ends with its bucket, a rolling window a
     * window past the bucket's end).
     *
     * @return the time, or empty when nothing in it still matters once it is old
     */
    public Optional<Instant> keptUntil() {
        Instant until = block == null ? null : block.until();
        if (holdUntil != null) {
            Instant most = written.plus(HOLD_KEPT);
            Instant hold = holdUntil.isAfter(most) ? most : holdUntil;
            until = until == null || hold.isAfter(until) ? hold : until;
        }
        for (Spent kept : spent) {
            int last = -1;
            for (int i = 0; i < kept.units().size(); i++) {
                if (kept.units().get(i) > 0) {
                    last = i;
                }
            }
            if (last < 0) {
                continue;
            }
            try {
                Instant ends = kept.first().plus(kept.bucket().multipliedBy(last + 1L));
                ends = kept.fixed() ? ends : ends.plus(kept.window());
                until = until == null || ends.isAfter(until) ? ends : until;
            } catch (ArithmeticException | DateTimeException _) {
                return Optional.of(Instant.MAX);
            }
        }
        return Optional.ofNullable(until);
    }

    /**
     * Whether a block is in force at a time.
     *
     * @param now the time
     * @return {@code true} when the state holds a block that has not ended by then
     */
    public boolean blockedAt(Instant now) {
        return block != null && block.until().isAfter(now);
    }

    /**
     * The same state without its block; the count of the host's blocks stays.
     *
     * @return the state
     */
    public StoredHost withoutBlock() {
        return new StoredHost(limit, ssthresh, ceiling, baseline, null, blocks, lastBlock, written, spent, holdUntil);
    }

    /**
     * The same state without a hold of its budgets: an operator cleared it.
     *
     * @return the state
     */
    public StoredHost withoutHold() {
        return new StoredHost(limit, ssthresh, ceiling, baseline, block, blocks, lastBlock, written, spent, null);
    }

    /**
     * The same state without its ceiling: it rose again.
     *
     * @return the state
     */
    public StoredHost withoutCeiling() {
        return new StoredHost(limit, ssthresh, null, baseline, block, blocks, lastBlock, written, spent, holdUntil);
    }

    /**
     * The same state, written at another time.
     *
     * @param time the time
     * @return the state
     */
    public StoredHost writtenAt(Instant time) {
        return new StoredHost(limit, ssthresh, ceiling, baseline, block, blocks, lastBlock, time, spent, holdUntil);
    }

    /**
     * A block of the host.
     *
     * @param until  when its cool-down ends
     * @param why    what it was told by: {@code BLOCKED} (a challenge or a stub page) or {@code REFUSED} (refusals in a
     *               window)
     * @param reason why in dc's words, such as {@code a cf-mitigated header}; never a URL, a header value or a body
     * @param count  the how many-th block of the host, from 1
     */
    public record Block(Instant until, String why, String reason, int count) {

        /**
         * Checks the block.
         *
         * @throws NullPointerException     when a part is {@code null}
         * @throws IllegalArgumentException when the count is under 1
         */
        public Block {
            Objects.requireNonNull(until, "until");
            Objects.requireNonNull(why, "why");
            Objects.requireNonNull(reason, "reason");
            if (count < 1) {
                throw new IllegalArgumentException("A block is the first or a later one, not " + count);
            }
        }
    }
}
