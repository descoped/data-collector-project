package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.CapacityModel;
import io.descoped.dc.test.simulator.CapacityModel.Quota;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A host that meters what it is asked by a quota (CapacityModel's), as an API does by points or units, each case the
 * text of a specification against the scripted source. What is asserted is what a caller sees: how the run ended, the
 * requests the quota refused, what was stored.
 */
@ExtendWith(TestServerExtension.class)
class HostBudgetTest {

    @Inject
    TestServer testServer;

    // a list and ten documents, one at a time, against a quota of 3 requests in any 2 seconds: the run is within its
    // caps, and the quota answers the third document 429 with a Retry-After longer than retry-after.max allows, so
    // the request is not sent again and the run ends FAILED. dc counts no units yet: the pin of what a budget changes
    @Test
    @Timeout(60)
    void thatAQuotaEndsARunWithinItsCaps() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.http.retry-after.max", "PT0.5S");
            CapacityModel host = CapacityModel.of(4, Duration.ofMillis(5),
                    request -> HostLimiterTest.listOrDocument(request, 10, Duration.ZERO))
                    .quota(Quota.requests(3, Duration.ofSeconds(2), false));
            host.install(engineCase.source());

            Ending ending = engineCase.run(HostLimiterTest.documents("quota", HostLimiterTest.limits(
                    "at most 1 at once"), "/docs/${id}"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("for a longer wait than"
                    + " data.collector.http.retry-after.max allows"), ending.causes()::toString);
            assertEquals(1, host.throttled(), "one request met the spent quota");
        }
    }
}
