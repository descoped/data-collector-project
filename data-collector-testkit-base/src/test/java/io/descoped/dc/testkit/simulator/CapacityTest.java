package io.descoped.dc.testkit.simulator;

import io.descoped.dc.testkit.simulator.Capacity.Quota;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A host with a capacity answers slower under load, 503 above its capacity, 429 above its rate, a challenge to a
 * burst, and meters a quota: each told from the requests it is given, with the time and the load each came with.
 */
class CapacityTest {

    static final Instant AT = Instant.parse("2026-06-01T10:00:00Z");

    static Received at(Instant at, int inFlight) {
        return new Received("GET", "/items", Map.of(), new byte[0], at, 0, inFlight);
    }

    @Test
    void theHostAnswersAsItsLoadAllows() {
        Capacity host = Capacity.of(2, Duration.ofMillis(10), request -> Answer.json("{}")).rate(3);

        Answer idle = host.answer(at(AT, 1));
        assertEquals(200, idle.status());
        assertEquals(Duration.ofMillis(10), idle.delay());
        assertEquals(Duration.ofMillis(20), host.answer(at(AT, 2)).delay(), "half its capacity doubles the time");
        assertEquals(503, host.answer(at(AT, 3)).status(), "above its capacity");
        Received fast = at(AT, 1);
        assertEquals(429, host.answer(fast).status(), "a fourth request within a second");
        assertEquals(Map.of("Retry-After", "1"), host.headers(fast));
        assertEquals(Map.of(), host.headers(fast), "the headers are given once");
        assertEquals(200, host.answer(at(AT.plusSeconds(2), 1)).status(), "a second later");
        assertEquals(List.of(3, 1, 1), List.of(host.answered(), host.busy(), host.told()));
    }

    @Test
    void aBurstIsChallenged() {
        Capacity host = Capacity.of(10, Duration.ZERO, request -> Answer.json("{}"))
                .burst(1, Duration.ofSeconds(1), true);
        host.answer(at(AT, 1));
        Received second = at(AT, 1);
        Answer challenge = host.answer(second);
        assertEquals(200, challenge.status());
        assertEquals(Capacity.CHALLENGE, new String(challenge.body()));
        assertEquals(Map.of("cf-mitigated", "challenge"), host.headers(second));
        assertEquals(1, host.challenged());
    }

    @Test
    void aBurstOverMoreThanASecondIsChallenged() {
        Capacity host = Capacity.of(10, Duration.ZERO, request -> Answer.json("{}"))
                .burst(3, Duration.ofSeconds(10), true).rate(2);
        for (double seconds : List.of(0.0, 1.5, 3.0)) {
            assertEquals(200, host.answer(at(AT.plusMillis((long) (seconds * 1000)), 1)).status(), seconds + " s");
        }
        Received fourth = at(AT.plusMillis(4500), 1);
        Answer challenge = host.answer(fourth);
        assertEquals(Capacity.CHALLENGE, new String(challenge.body()), "four requests within ten seconds");
        assertEquals(Map.of("cf-mitigated", "challenge"), host.headers(fourth));
        assertEquals(1, host.challenged());
        assertEquals(0, host.told(), "the rate is still counted over one second");
    }

    @Test
    void aQuotaIsSpentAndTold() {
        Capacity host = Capacity.of(10, Duration.ZERO, request -> Answer.json("{}"))
                .quota(Quota.requests(2, Duration.ofMinutes(1), true).told());
        Received first = at(AT, 1);
        host.answer(first);
        assertEquals(Map.of(Capacity.REMAINING, "1", Capacity.RESET, "60"), host.headers(first));
        host.answer(at(AT.plusSeconds(1), 1));
        Received refused = at(AT.plusSeconds(30), 1);
        assertEquals(429, host.answer(refused).status());
        assertEquals("30", host.headers(refused).get("Retry-After"));
        assertEquals(200, host.answer(at(AT.plusSeconds(60), 1)).status(), "the next window");
        assertEquals(3, host.unitsSpent());
        assertEquals(1, host.throttled());
        assertTrue(host.answered() >= 3);
    }
}
