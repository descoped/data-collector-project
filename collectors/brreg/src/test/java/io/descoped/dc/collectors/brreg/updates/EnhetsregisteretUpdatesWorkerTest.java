package io.descoped.dc.collectors.brreg.updates;

import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * enhetsregisteret-updates-spec.dc against Enhetsregisteret itself (https://data.brreg.no/enhetsregisteret/api/docs/):
 * a live test, run by -P live. 500 updates, each with its unit's document.
 */
class EnhetsregisteretUpdatesWorkerTest {

    @Tag("live")
    @Test
    @Timeout(600)
    void thatTheUpdatesAreCollected() throws Exception {
        try (SpecificationCase engineCase = SpecificationCase.open().allowRealRequests().limit(500)
                .configure("data.collector.worker.threads", "20")) {
            Run run = engineCase.start(Brreg.spec(UpdatesGoldenRunTest.SPEC));
            // more than the 30 seconds a case waits for a run
            run.thread().join(Duration.ofSeconds(540).toMillis());
            run.awaitEnd().assertCompleted();
            assertFalse(engineCase.positions(UpdatesGoldenRunTest.TOPIC).isEmpty(), "the register gives updates");
        }
    }
}
