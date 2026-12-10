package io.descoped.dc.api.model.api;

import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * How many requests a source takes in a time: <code>at most 10 per second</code>. dc spaces the requests to the
 * source's host evenly, one each {@code per / requests}.
 *
 * @param requests the most requests in the time, from 1
 * @param per      the time: {@link ChronoUnit#SECONDS} or {@link ChronoUnit#MINUTES}
 */
public record Rate(int requests, ChronoUnit per) {

    /**
     * Creates the rate.
     *
     * @param requests the most requests in the time
     * @param per      the time
     * @throws NullPointerException     if the time is {@code null}
     * @throws IllegalArgumentException if the requests are fewer than 1, or the time is not a second or a minute
     */
    public Rate {
        if (requests < 1) {
            throw new IllegalArgumentException("requests is less than 1: " + requests);
        }
        Objects.requireNonNull(per, "per");
        if (per != ChronoUnit.SECONDS && per != ChronoUnit.MINUTES) {
            throw new IllegalArgumentException("per is not SECONDS or MINUTES: " + per);
        }
    }
}
