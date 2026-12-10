package io.descoped.dc.api.model.api;

import java.time.Duration;
import java.util.Objects;

/**
 * When a {@link Request} is sent again: while the response has the status, after each wait.
 *
 * @param status the status code that makes the request be sent again
 * @param every  the time to wait before the request is sent again
 */
public record Retry(int status, Duration every) {

    /**
     * Creates the retry.
     *
     * @param status the status code
     * @param every  the time to wait
     * @throws NullPointerException     if the time is {@code null}
     * @throws IllegalArgumentException if the status is not a status code, or the time is not longer than zero
     */
    public Retry {
        StatusRange.check(status, "status");
        Objects.requireNonNull(every, "every");
        if (every.isNegative() || every.isZero()) {
            throw new IllegalArgumentException("every is not longer than zero: " + every);
        }
    }
}
