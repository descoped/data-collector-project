package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.CapacityModel;
import io.descoped.dc.test.simulator.CapacityModel.Quota;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A host that meters what it is asked by a quota (CapacityModel's), as an API does by points or units, each case the
 * text of a specification against the scripted source. What is asserted is what a caller sees: how the run ended, the
 * requests the quota refused, what was stored. The windows a text may write are a minute or longer, so the cases that
 * run to their end are paced by what the source says (what is left and when it renews) or by its Retry-After.
 */
@ExtendWith(TestServerExtension.class)
class HostBudgetTest {

    // the budget of a text that the source paces: what is left and when it renews, as the quota's headers say
    private static final String TOLD = """
            limits {
                  at most 1 at once
                  budget 1000 per 1m {
                    left from header "X-RateLimit-Remaining"
                    renews from header "X-RateLimit-Reset" as seconds
                  }
                }""";

    @Inject
    TestServer testServer;

    // a list and ten documents, one at a time, against a quota of 3 requests in each fixed 2 seconds that says what is
    // left and when it renews: dc waits for each renewal, so the quota refuses nothing and the run completes. Without
    // the budget, the quota answered the fourth request 429 with a Retry-After longer than retry-after.max allows, and
    // the run ended FAILED
    @Test
    @Timeout(60)
    void thatABudgetToldByTheSourceKeepsARunWithinItsQuota() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.http.retry-after.max", "PT0.5S");
            CapacityModel host = CapacityModel.of(4, Duration.ofMillis(5),
                    request -> HostLimiterTest.listOrDocument(request, 10, Duration.ZERO))
                    .quota(Quota.requests(3, Duration.ofSeconds(2), true).told());
            host.install(engineCase.source());

            Ending ending = engineCase.run(HostLimiterTest.documents("quota", TOLD, "/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(0, host.throttled(), "the quota refused nothing");
            assertEquals(11, host.unitsSpent());
            assertEquals(10, engineCase.positions("quota").size());
        }
    }

    // the same quota, and a budget-wait shorter than any renewal: the request that would wait fails, the run's work
    // on the host ends, and the run ends FAILED, every place given back
    @Test
    @Timeout(60)
    void thatAWaitPastBudgetWaitEndsTheRunsWorkOnTheHost() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.limits.budget-wait", "PT0.05S");
            CapacityModel host = CapacityModel.of(4, Duration.ofMillis(5),
                    request -> HostLimiterTest.listOrDocument(request, 10, Duration.ZERO))
                    .quota(Quota.requests(3, Duration.ofSeconds(2), true).told());
            host.install(engineCase.source());

            Ending ending = engineCase.run(HostLimiterTest.documents("waited", TOLD, "/docs/${id}"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("data.collector.limits.budget-wait"),
                    ending.causes()::toString);
            assertEquals(0, host.throttled(), "the quota refused nothing");
            assertTrue(host.unitsSpent() <= 3, "no request after the budget was spent: " + host.unitsSpent());
        }
    }

    // a quota of 3 in each fixed 2 seconds that says nothing but its Retry-After, longer than retry-after.max, and a
    // budget the text declares: each 429 holds the budget until then, the request is sent again after it, and the run
    // completes; the limit is never cut and the host never paused by those answers
    @Test
    @Timeout(60)
    void thatALongRetryAfterHoldsTheBudgetWithoutACut() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.http.retry-after.max", "PT0.5S");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            CapacityModel host = CapacityModel.of(4, Duration.ofMillis(5),
                    request -> HostLimiterTest.listOrDocument(request, 5, Duration.ZERO))
                    .quota(Quota.requests(3, Duration.ofSeconds(2), true));
            host.install(engineCase.source());

            Ending ending = engineCase.run(HostLimiterTest.documents("held", HostLimiterTest.limits(
                    "at most 1 at once\n      budget 1000 per 1m"), "/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(5, engineCase.positions("held").size());
            assertTrue(host.throttled() >= 1, "the quota answered 429: " + host.throttled());
            assertEquals(List.of(), limits.paused, "no pause");
            assertTrue(limits.to.isEmpty() || limits.to.stream().allMatch(to -> to >= 1),
                    "no cut: " + limits.to);
        }
    }

    // a login whose answer says it cost 1000 units, and a cost line that takes the number a header gives: a login's
    // answer is never read for its cost, so the documents are not held back, and the run completes at once
    @Test
    @Timeout(60)
    void thatALoginsAnswerIsNeverReadForItsCost() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.limits.budget-wait", "PT0.05S");
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json("{\"access_token\": \"tok\"}");
                case "/items" -> Answer.json(HostLimiterTest.items(4));
                default -> Answer.json("{}");
            });
            engineCase.source().answerHeaders(request -> request.path().equals("/token")
                    ? Map.of("X-Cost", "1000") : Map.of());

            Ending ending = engineCase.run("""
                    specification LIMITED "a login's cost" {
                      uses api 1, auth 1, jq 1
                      topic "login-cost"
                      source "https://source.test" {
                        limits {
                          budget 6000 per 1m
                          cost 1 or header "X-Cost"
                        }
                      }

                      auth api {
                        post "https://source.test/token" {
                          body form "grant_type=client_credentials"
                          next token = jq '.access_token'
                        }
                        header X-Session = "Bearer ${token}"
                      }

                      get list "/items" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "/docs/${id}" {
                        auth api
                        store doc
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(4, engineCase.positions("login-cost").size());
        }
    }
}
