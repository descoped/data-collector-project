package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.api.Comparison;

import java.time.Duration;
import java.util.Objects;

/**
 * What a {@link JourneyRequest} waits for: two values of its answer compared, as a feed's {@code stop when} compares
 * them. The request is sent again every while until the comparison holds; past the longest wait, counted from its
 * first sending, the run fails.
 *
 * @param left       the left value, read from the answer
 * @param comparison how the two compare
 * @param right      the right value, read from the answer
 * @param every      the wait before the request is sent again, longer than zero
 * @param upTo       the longest wait, longer than zero
 */
public record AnswerWait(Query left, Comparison comparison, Query right, Duration every, Duration upTo) {

    /**
     * Creates the wait.
     *
     * @param left       the left value
     * @param comparison how the two compare
     * @param right      the right value
     * @param every      the wait between two sendings
     * @param upTo       the longest wait
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if a wait is not longer than zero
     */
    public AnswerWait {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(comparison, "comparison");
        Objects.requireNonNull(right, "right");
        Objects.requireNonNull(every, "every");
        Objects.requireNonNull(upTo, "upTo");
        if (every.isNegative() || every.isZero()) {
            throw new IllegalArgumentException("every is not longer than zero: " + every);
        }
        if (upTo.isNegative() || upTo.isZero()) {
            throw new IllegalArgumentException("upTo is not longer than zero: " + upTo);
        }
    }

    /**
     * The sign and the waits, without the queries.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "AnswerWait[" + comparison.sign() + ", every=" + every + ", upTo=" + upTo + "]";
    }
}
