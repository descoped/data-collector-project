package io.descoped.dc.core.limits;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The kind of an answer for the limiter, decided in one place, on plain values: the status, the headers, the content
 * type and the first bytes, and what the request accepts; never the URL.
 */
class OutcomesTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    static final byte[] JSON = "{\"a\": 1}".getBytes(StandardCharsets.UTF_8);
    static final byte[] HTML = "﻿  <!DOCTYPE html><html></html>".getBytes(StandardCharsets.UTF_8);

    static Outcome kind(int status) {
        return kind(status, Map.of());
    }

    static Outcome kind(int status, Map<String, List<String>> headers) {
        return Outcomes.of(OptionalInt.of(status), headers, "application/json", JSON, List.of(), false, NOW).outcome();
    }

    @Test
    void thatTheStatusDecidesTheKind() {
        for (int status : new int[]{200, 201, 204, 301, 302, 304, 404, 410}) {
            assertEquals(Outcome.OK, kind(status), "status " + status);
        }
        for (int status : new int[]{429, 503, 500, 502, 504}) {
            assertEquals(Outcome.BUSY, kind(status), "status " + status);
        }
        assertEquals(Outcome.REFUSED, kind(401));
        assertEquals(Outcome.REFUSED, kind(403));
        for (int status : new int[]{400, 405, 409, 422, 501, 505, 100}) {
            assertEquals(Outcome.OTHER, kind(status), "status " + status);
        }
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.empty(), Map.of(), null, new byte[0], List.of(), false, NOW)
                .outcome(), "a fetch without a status that succeeded");
    }

    @Test
    void thatABusyHostThatSaysWhenIsToldWithItsWait() {
        Answer told = Outcomes.of(OptionalInt.of(429), Map.of("retry-after", List.of("7")), null, new byte[0],
                List.of(), false, NOW);
        assertEquals(Outcome.BUSY_TOLD, told.outcome());
        assertEquals(Optional.of(Duration.ofSeconds(7)), told.retryAfter());
        assertEquals("status 429 with Retry-After", told.why());
        assertEquals(Outcome.BUSY_TOLD, kind(503, Map.of("Retry-After", List.of("Sun, 06 Dec 2026 10:00:30 GMT"))));
        assertEquals(Outcome.BUSY, kind(503, Map.of("Retry-After", List.of("soon"))), "a Retry-After that is no wait");
        assertEquals(Outcome.BUSY, kind(500, Map.of("Retry-After", List.of("7"))), "only 429 and 503 are told");
    }

    @Test
    void thatALoginsExpiryIsNoRefusal() {
        assertEquals(Outcome.OTHER, Outcomes.of(OptionalInt.of(401), Map.of(), null, new byte[0], List.of(), true,
                NOW).outcome());
        assertEquals(Outcome.REFUSED, Outcomes.of(OptionalInt.of(403), Map.of(), null, new byte[0], List.of(), true,
                NOW).outcome(), "a 403 renews nothing");
    }

    @Test
    void thatAChallengeIsABlock() {
        Answer flagged = Outcomes.of(OptionalInt.of(200), Map.of("CF-Mitigated", List.of("challenge")), "text/html",
                HTML, List.of(), false, NOW);
        assertEquals(Outcome.BLOCKED, flagged.outcome());
        assertEquals("a cf-mitigated header", flagged.why());
        assertEquals(Outcome.BLOCKED, kind(403, Map.of("cf-mitigated", List.of("challenge"))), "whatever the status");

        List<String> json = List.of("application/json");
        assertEquals(Outcome.BLOCKED, Outcomes.of(OptionalInt.of(200), Map.of(), "text/html; charset=utf-8",
                JSON, json, false, NOW).outcome(), "HTML by its content type");
        assertEquals(Outcome.BLOCKED, Outcomes.of(OptionalInt.of(200), Map.of(), "application/json", HTML,
                List.of("application/xml, text/xml;q=0.9"), false, NOW).outcome(), "HTML by its first bytes");
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(200), Map.of(), "text/html", HTML, List.of(), false, NOW)
                .outcome(), "a request that accepts anything takes HTML");
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(200), Map.of(), "text/html", HTML,
                List.of("application/json, text/html"), false, NOW).outcome(), "a request that accepts HTML takes it");
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(404), Map.of(), "text/html", HTML, json, false, NOW)
                .outcome(), "an error page is not a challenge: its status decides");
    }

    @Test
    void thatWhatTheRequestAcceptsIsReadFromItsAcceptHeader() {
        assertTrue(Outcomes.acceptsOnlyJsonOrXml(List.of("application/json")));
        assertTrue(Outcomes.acceptsOnlyJsonOrXml(List.of("application/vnd.api+json", "application/atom+xml")));
        assertFalse(Outcomes.acceptsOnlyJsonOrXml(List.of()));
        assertFalse(Outcomes.acceptsOnlyJsonOrXml(List.of("*/*")));
        assertFalse(Outcomes.acceptsOnlyJsonOrXml(List.of("application/json, */*;q=0.1")));
        assertTrue(Outcomes.isHtml(null, "<html lang=\"no\">".getBytes(StandardCharsets.UTF_8)));
        assertFalse(Outcomes.isHtml("application/xml", "<?xml version=\"1.0\"?><html/>".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void thatAnAttemptWithoutAnAnswerIsBusyOnlyWhenTheHostDidNotAnswer() {
        assertEquals(Outcome.BUSY, Outcomes.ofFailure(new RuntimeException(new TimeoutException())).outcome());
        assertEquals(Outcome.BUSY, Outcomes.ofFailure(new CompletionException(new HttpTimeoutException("t")))
                .outcome());
        assertEquals(Outcome.BUSY, Outcomes.ofFailure(new ConnectException("refused")).outcome());
        assertEquals(Outcome.BUSY, Outcomes.ofFailure(new IOException("Connection reset")).outcome());
        assertEquals(Outcome.OTHER, Outcomes.ofFailure(new IllegalArgumentException("a bad header")).outcome());
    }
}
