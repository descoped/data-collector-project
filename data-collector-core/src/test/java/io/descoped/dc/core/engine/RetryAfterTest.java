package io.descoped.dc.core.engine;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * The wait a Retry-After asks for, on plain values: whole seconds, an HTTP date counted from now, a date that has
 * passed, and what is neither.
 */
class RetryAfterTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

    @Test
    void thatSecondsAndADateAreAWait() {
        assertEquals(Duration.ofSeconds(120), RetryAfter.parse("120", NOW));
        assertEquals(Duration.ZERO, RetryAfter.parse("0", NOW));
        assertEquals(Duration.ofSeconds(30), RetryAfter.parse("Sun, 06 Dec 2026 10:00:30 GMT", NOW));
        assertEquals(Duration.ZERO, RetryAfter.parse("Sun, 06 Dec 2026 09:59:00 GMT", NOW), "a date that has passed");
        assertEquals(Duration.ofSeconds(Long.MAX_VALUE), RetryAfter.parse("99999999999999999999", NOW),
                "more seconds than a long holds is longer than any bound");
    }

    @Test
    void thatWhatIsNeitherIsNoWait() {
        assertNull(RetryAfter.parse("", NOW));
        assertNull(RetryAfter.parse("-5", NOW));
        assertNull(RetryAfter.parse("1.5", NOW));
        assertNull(RetryAfter.parse("soon", NOW));
    }

    @Test
    void thatTheHeaderIsFoundInAnyCase() {
        assertEquals(Duration.ofSeconds(2), RetryAfter.of(Map.of("retry-after", List.of("2", "9")), NOW));
        assertNull(RetryAfter.of(Map.of("Content-Type", List.of("text/plain")), NOW));
    }
}
