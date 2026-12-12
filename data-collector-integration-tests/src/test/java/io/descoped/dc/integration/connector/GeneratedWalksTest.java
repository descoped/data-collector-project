package io.descoped.dc.integration.connector;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Made-up walks of the test connector {@code catalog 1} ({@link WalkGenerator}: a catalog, a text, one to three passes
 * after changes of the catalog, each perhaps stopped by a refused publish or the task's limit, and shelves the catalog
 * starts over before the run that goes on), held pass by pass to the reference ({@link WalkOracle}), on one to four
 * places and checkpoints of every size. {@code -Dcomparison.seed=... -Dcomparison.walk=...} runs one again alone,
 * {@code -Dcomparison.walks=...} more.
 */
@ExtendWith(TestServerExtension.class)
class GeneratedWalksTest {

    @Inject
    TestServer testServer;

    @Test
    @Timeout(value = 20, unit = TimeUnit.MINUTES)
    void thatEveryWalkWritesEachPositionOnceAcrossItsStops() throws InterruptedException {
        List<String> broken = new ArrayList<>();
        WalkOracle.Coverage coverage = new WalkOracle.Coverage();
        for (int number : WalkGenerator.numbers()) {
            WalkGenerator.WalkCase walkCase = WalkGenerator.generate(WalkGenerator.seed(), number);
            List<String> wrong = WalkOracle.broken(testServer, walkCase, coverage);
            if (!wrong.isEmpty() && broken.add(number + " " + wrong.getFirst()) && broken.size() == 1) {
                broken.add(walkCase.describe() + "\n" + String.join("\n", wrong));
            }
        }
        assertEquals(List.of(), broken);
        if (WalkGenerator.numbers().size() == WalkGenerator.WALKS) {
            assertTrue(coverage.refused > 50 && coverage.limited > 20 && coverage.restartedAfterStop > 10
                    && coverage.restartedBetweenPasses > 5 && coverage.laterPasses > 150
                    && coverage.repeatedWithAStop > 30, coverage.toString());
        }
    }
}
