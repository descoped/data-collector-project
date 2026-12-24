package io.descoped.dc.core.admission;

import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmissionRefusedException.Reason;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.admission.ClientAdmissions.Admission;
import io.descoped.dc.core.admission.ClientAdmissions.Verdict;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A client outside dc at the host limiter: the rules of the operator hold for its requests, what one spent and a block
 * stay when it has ended, what it says of an answer is read as an answer is, and no place is lost when it goes away.
 */
class ClientAdmissionsTest {

    private static final URI VENDOR = URI.create("https://api.vendor.example/v1/messages");
    // long enough on a busy machine, and short for what is refused as late
    private static final Duration SOON = Duration.ofSeconds(20);
    private static final Duration BRIEFLY = Duration.ofMillis(50);

    private final HostLimiters registry = new HostLimiters();

    private ClientAdmissions admissions(String limits, Duration lifetime) {
        return new ClientAdmissions(Map.of(URI.create("https://api.vendor.example"), TextModels.read("""
                specification Vendor "a vendor" {
                  uses api 1, jq 1
                  topic "vendor"
                  source "https://api.vendor.example" {
                    limits {
                      %s
                    }
                  }
                  get request "/" {
                    items jq '.[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """.formatted(limits))), Map.of(), registry, lifetime);
    }

    private HostState host() {
        return registry.host("api.vendor.example").orElseThrow();
    }

    private static byte[] json(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static Reason refused(ClientAdmissions admissions) {
        return assertThrows(AdmissionRefusedException.class, () -> admissions.admit(VENDOR, "POST", BRIEFLY)).reason();
    }

    @Test
    void thatAPlaceIsHeldUntilTheAnswerIsTold() throws Exception {
        try (ClientAdmissions admissions = admissions("at most 1 at once", ClientAdmissions.LIFETIME)) {
            Admission first = admissions.admit(VENDOR, "POST", SOON);
            assertEquals(1, host().inFlight());
            assertEquals(Reason.LATE, refused(admissions));

            assertEquals(Verdict.ACCEPTED, first.answered(200, Map.of(), null));
            assertEquals(0, host().inFlight());
            assertNull(first.answered(200, Map.of(), null), "it ended once");
            assertFalse(first.giveUp());
            assertNull(admissions.find(first.id()));

            Admission given = admissions.admit(VENDOR, "POST", SOON);
            assertTrue(given.giveUp());
            assertEquals(0, host().inFlight());
        }
        assertEquals(0, registry.openPasses());
    }

    // 900 units of a budget of 100 a second: the next waits about 8 seconds, though no request was open meanwhile
    @Test
    void thatTheCostIsReadOfWhatTheClientTellsAndStaysOnTheHost() throws Exception {
        try (ClientAdmissions admissions = admissions("""
                budget 6000 per 1m
                cost 10 or jq '.usage.total'""", ClientAdmissions.LIFETIME)) {
            Admission first = admissions.admit(VENDOR, "POST", SOON);
            assertTrue(first.readsBody());
            first.answered(200, Map.of("content-type", List.of("application/json")), json("""
                    {"usage": {"total": 900}}"""));
            assertEquals(900, host().budgets().getFirst().spent());
            assertEquals(Reason.LATE, refused(admissions));
        }
    }

    @Test
    void thatTheVendorsOwnCountLowersTheBudget() throws Exception {
        try (ClientAdmissions admissions = admissions("""
                budget 6000 per 1m {
                  left from header "x-ratelimit-remaining"
                }""", ClientAdmissions.LIFETIME)) {
            Admission first = admissions.admit(VENDOR, "POST", SOON);
            first.answered(200, Map.of("x-ratelimit-remaining", List.of("7")), null);
            assertEquals(7, host().budgets().getFirst().sourceLeft());
        }
    }

    @Test
    void thatABusyAnswerPausesTheHostAndABlockRefusesTheNext() throws Exception {
        try (ClientAdmissions admissions = admissions("blocked when status 451", ClientAdmissions.LIFETIME)) {
            Admission busy = admissions.admit(VENDOR, "POST", SOON);
            assertEquals(Verdict.ACCEPTED, busy.answered(429, Map.of("retry-after", List.of("30")), null));
            assertEquals(Reason.LATE, refused(admissions), "the host is paused");
        }
        registry.clear();
        try (ClientAdmissions admissions = admissions("blocked when status 451", ClientAdmissions.LIFETIME)) {
            Admission blocked = admissions.admit(VENDOR, "POST", SOON);
            assertEquals(Verdict.BLOCKED, blocked.answered(451, Map.of(), null));
            for (int i = 0; i < 3; i++) {
                assertEquals(Reason.BLOCKED, refused(admissions));
            }
            assertTrue(registry.clearBlock("api.vendor.example"));
            // the blocks a client met never end its access for good, as they end a run's
            admissions.admit(VENDOR, "POST", SOON).close();
        }
    }

    @Test
    @Timeout(30)
    void thatARequestNeverReportedGivesItsPlaceBack() throws Exception {
        try (ClientAdmissions admissions = admissions("at most 1 at once", Duration.ofMillis(50))) {
            Admission lost = admissions.admit(VENDOR, "POST", SOON);
            Admission next = admissions.admit(VENDOR, "POST", SOON);
            assertNull(admissions.find(lost.id()));
            assertFalse(lost.failed());
            next.close();
        }
        assertEquals(0, registry.openPasses());
    }

    @Test
    void thatClosingGivesEveryPlaceBackAndAdmitsNoMore() throws Exception {
        ClientAdmissions admissions = admissions("at most 4 at once", ClientAdmissions.LIFETIME);
        admissions.admit(VENDOR, "POST", SOON);
        admissions.admit(VENDOR, "POST", SOON);
        admissions.close();
        assertEquals(0, registry.openPasses());
        assertEquals(Reason.LATE, refused(admissions));
        assertEquals(0, registry.openPasses());
    }

    @Test
    void thatOnlyADeclaredHostIsAdmitted() {
        try (ClientAdmissions admissions = admissions("at most 4 at once", ClientAdmissions.LIFETIME)) {
            URI other = URI.create("https://other.example/");
            assertTrue(admissions.declares(VENDOR));
            assertFalse(admissions.declares(other));
            assertThrows(IllegalArgumentException.class, () -> admissions.admit(other, "GET", SOON));
            assertTrue(registry.host("other.example").isEmpty());
        }
    }
}
