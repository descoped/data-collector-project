package io.descoped.dc.api.node;

import java.util.concurrent.TimeUnit;

/**
 * A rule that waits and retries a request while the response has a given status code.
 *
 * @param statusCode the status code that makes the request retry
 * @param duration   the unit of the wait
 * @param amount     the length of the wait, in {@code duration} units
 */
public record HttpStatusRetryWhile(Integer statusCode, TimeUnit duration, Integer amount) implements Validator {
}
