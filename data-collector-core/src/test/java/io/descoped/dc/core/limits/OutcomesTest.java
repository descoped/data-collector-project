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
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The kind of an answer for the limiter, decided in one place, on plain values: the status, the headers, the content
 * type and the first bytes, and what the request accepts; never the URL.
 */
class OutcomesTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    static final byte[] JSON = "{\"a\": 1}".getBytes(StandardCharsets.UTF_8);
    static final byte[] HTML = "﻿  <!DOCTYPE html><html></html>".getBytes(StandardCharsets.UTF_8);

    // an answer whose size is its first bytes, read with no signals of a text
    static Answer answer(OptionalInt status, Map<String, List<String>> headers, String type, byte[] body,
                         List<String> accepts, boolean renews) {
        return Outcomes.of(status, headers, type, body, body.length, accepts, renews, Signals.NONE, NOW);
    }

    static Outcome kind(int status) {
        return kind(status, Map.of());
    }

    static Outcome kind(int status, Map<String, List<String>> headers) {
        return answer(OptionalInt.of(status), headers, "application/json", JSON, List.of(), false).outcome();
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
        assertEquals(Outcome.OK, answer(OptionalInt.empty(), Map.of(), null, new byte[0], List.of(), false)
                .outcome(), "a fetch without a status that succeeded");
    }

    @Test
    void thatABusyHostThatSaysWhenIsToldWithItsWait() {
        Answer told = answer(OptionalInt.of(429), Map.of("retry-after", List.of("7")), null, new byte[0],
                List.of(), false);
        assertEquals(Outcome.BUSY_TOLD, told.outcome());
        assertEquals(Optional.of(Duration.ofSeconds(7)), told.retryAfter());
        assertEquals("status 429 with Retry-After", told.why());
        assertEquals(Outcome.BUSY_TOLD, kind(503, Map.of("Retry-After", List.of("Sun, 06 Dec 2026 10:00:30 GMT"))));
        assertEquals(Outcome.BUSY, kind(503, Map.of("Retry-After", List.of("soon"))), "a Retry-After that is no wait");
        assertEquals(Outcome.BUSY, kind(500, Map.of("Retry-After", List.of("7"))), "only 429 and 503 are told");
    }

    @Test
    void thatALoginsExpiryIsNoRefusal() {
        assertEquals(Outcome.OTHER, answer(OptionalInt.of(401), Map.of(), null, new byte[0], List.of(), true).outcome());
        assertEquals(Outcome.REFUSED, answer(OptionalInt.of(403), Map.of(), null, new byte[0], List.of(), true).outcome(), "a 403 renews nothing");
    }

    @Test
    void thatAChallengeIsABlock() {
        Answer flagged = answer(OptionalInt.of(200), Map.of("CF-Mitigated", List.of("challenge")), "text/html",
                HTML, List.of(), false);
        assertEquals(Outcome.BLOCKED, flagged.outcome());
        assertEquals("a cf-mitigated header", flagged.why());
        assertEquals(Outcome.BLOCKED, kind(403, Map.of("cf-mitigated", List.of("challenge"))), "whatever the status");

        List<String> json = List.of("application/json");
        assertEquals(Outcome.BLOCKED, answer(OptionalInt.of(200), Map.of(), "text/html; charset=utf-8",
                JSON, json, false).outcome(), "HTML by its content type");
        assertEquals(Outcome.BLOCKED, answer(OptionalInt.of(200), Map.of(), "application/json", HTML,
                List.of("application/xml, text/xml;q=0.9"), false).outcome(), "HTML by its first bytes");
        assertEquals(Outcome.OK, answer(OptionalInt.of(200), Map.of(), "text/html", HTML, List.of(), false)
                .outcome(), "a request that accepts anything takes HTML");
        assertEquals(Outcome.OK, answer(OptionalInt.of(200), Map.of(), "text/html", HTML,
                List.of("application/json, text/html"), false).outcome(), "a request that accepts HTML takes it");
        assertEquals(Outcome.OK, answer(OptionalInt.of(404), Map.of(), "text/html", HTML, json, false)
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
    void thatTheSignalsOfTheTextAreReadBesidesDcsOwn() {
        Signals signals = new Signals(Set.of(420), Set.of(451, 429), 2048);
        Answer busy = Outcomes.of(OptionalInt.of(420), Map.of("Retry-After", List.of("3")), null, JSON, 4096,
                List.of(), false, signals, NOW);
        assertEquals(Outcome.BUSY_TOLD, busy.outcome());
        assertEquals(Optional.of(Duration.ofSeconds(3)), busy.retryAfter());
        assertEquals("status 420, which the specification declares busy with Retry-After", busy.why());
        assertEquals(Outcome.BUSY, Outcomes.of(OptionalInt.of(420), Map.of(), null, JSON, 4096, List.of(), false,
                signals, NOW).outcome(), "busy without a Retry-After");
        assertEquals(Outcome.OTHER, Outcomes.of(OptionalInt.of(420), Map.of(), null, JSON, 4096, List.of(), false,
                Signals.NONE, NOW).outcome(), "another text's signals are not this one's");
        Answer blocked = Outcomes.of(OptionalInt.of(451), Map.of(), null, JSON, 4096, List.of(), false, signals,
                NOW);
        assertEquals(Outcome.BLOCKED, blocked.outcome());
        assertEquals("status 451, which the specification declares a block", blocked.why());
        assertEquals(Outcome.BLOCKED, Outcomes.of(OptionalInt.of(429), Map.of("Retry-After", List.of("3")), null,
                JSON, 4096, List.of(), false, signals, NOW).outcome(), "a text may read 429 as a block");
        Answer small = Outcomes.of(OptionalInt.of(200), Map.of(), "text/html", HTML, 2047, List.of(), false,
                signals, NOW);
        assertEquals(Outcome.BLOCKED, small.outcome());
        assertEquals("a 200 response smaller than the size the specification declares for content", small.why());
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(200), Map.of(), "text/html", HTML, 2048, List.of(),
                false, signals, NOW).outcome(), "an answer of the size is content");
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(404), Map.of(), "text/html", HTML, 10, List.of(), false,
                signals, NOW).outcome(), "only an answer 2xx is a block page by its size");
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.empty(), Map.of(), null, new byte[0], 0, List.of(), false,
                signals, NOW).outcome(), "a fetch without a status is no block page by its size");
        for (int bodiless : List.of(204, 205)) {
            assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(bodiless), Map.of(), null, new byte[0], 0, List.of(),
                    false, signals, NOW).outcome(), bodiless + " has no body: never a block page by its size");
        }
        Signals login = signals.ofALogin();
        assertEquals(0, login.blockedUnderBytes(), "a login's answer is never read by its size");
        assertEquals(signals.busy(), login.busy());
        assertEquals(signals.blocked(), login.blocked(), "the statuses hold for a login's request too");
        assertEquals(Outcome.OK, Outcomes.of(OptionalInt.of(200), Map.of(), "application/json", JSON, 40, List.of(), false,
                login, NOW).outcome(), "a short token");
        assertEquals(Outcome.BLOCKED, Outcomes.of(OptionalInt.of(451), Map.of(), null, JSON, 40, List.of(), false,
                login, NOW).outcome());
        assertSame(Signals.NONE, Signals.NONE.ofALogin());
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
