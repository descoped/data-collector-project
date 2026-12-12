package io.descoped.dc.collectors.brreg.enheter;

import io.descoped.dc.collectors.brreg.Brreg;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * enhetsregisteret-test-spec.dc against Enhetsregisteret itself (https://data.brreg.no/enhetsregisteret/api/docs/):
 * a live test, run by -P live, so a register that changes fails here and not in a pull request. Five units.
 */
class EnhetsregisteretWorkerTest {

    @Tag("live")
    @Test
    @Timeout(120)
    void thatTheUnitsAreCollected() throws Exception {
        try (SpecificationCase engineCase = SpecificationCase.open().allowRealRequests().limit(5)) {
            engineCase.run(Brreg.spec(EnheterGoldenRunTest.SPEC)).assertCompleted();
            assertFalse(engineCase.positions(EnheterGoldenRunTest.TOPIC).isEmpty(), "the register gives units");
        }
    }
}
