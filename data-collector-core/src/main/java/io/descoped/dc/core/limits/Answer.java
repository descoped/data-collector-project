package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * What one attempt's answer was, as the limiter reads it ({@link Outcomes}): its kind, the wait its
 * {@code Retry-After} asked for, and why it is of that kind, in words that hold no URL, no header value and no body.
 *
 * @param outcome    the kind
 * @param retryAfter the wait a {@code Retry-After} asked for, when the answer had one
 * @param why        why the answer is of its kind, such as {@code status 429 with Retry-After}
 */
public record Answer(Outcome outcome, Optional<Duration> retryAfter, String why) {

    /**
     * Checks an answer.
     *
     * @param outcome    the kind
     * @param retryAfter the wait a {@code Retry-After} asked for
     * @param why        why the answer is of its kind
     * @throws NullPointerException when a part is {@code null}
     */
    public Answer {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(retryAfter, "retryAfter");
        Objects.requireNonNull(why, "why");
    }

    /**
     * An answer without a {@code Retry-After}.
     *
     * @param outcome the kind
     * @param why     why the answer is of its kind
     * @return the answer
     */
    public static Answer of(Outcome outcome, String why) {
        return new Answer(outcome, Optional.empty(), why);
    }
}
