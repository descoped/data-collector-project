package io.descoped.dc.core;

import io.descoped.dc.core.CaseRunner.CaseOutcome;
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
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The made-up cases of the comparison of the engines ({@link CaseGenerator}), each run on the engine the development
 * switch {@code dc.engine} picks: every case keeps the guarantees of the stream ({@link StreamGuarantees}), with its
 * fault and after its resume. A case that breaks one is made as small as it can be ({@link CaseShrinker}), and the
 * failure shows its seed and number, the text of its specification, the script of its source and its outcome;
 * {@code -Dcomparison.seed=... -Dcomparison.case=...} runs it again alone.
 */
@ExtendWith(TestServerExtension.class)
class GeneratedCasesTest {

    @Inject
    TestServer testServer;

    @Test
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    void thatEveryCaseKeepsTheGuaranteesOfTheStream() throws InterruptedException {
        CaseRunner runner = new CaseRunner(testServer);
        CaseCoverage coverage = new CaseCoverage();
        List<Integer> broken = new ArrayList<>();
        GeneratedCase first = null;
        for (int number : CaseGenerator.numbers()) {
            GeneratedCase generated = CaseGenerator.generate(CaseGenerator.seed(), number);
            coverage.count(generated);
            if (!StreamGuarantees.broken(generated, runner.run(generated)).isEmpty()) {
                broken.add(number);
                first = first == null ? generated : first;
            }
        }
        if (first != null) {
            GeneratedCase smallest = CaseShrinker.shrink(first, candidate -> breaks(runner, candidate));
            CaseOutcome outcome = runner.run(smallest);
            fail(broken.size() + " cases break the guarantees: " + broken + "\nthe first, made smaller:\n"
                    + StreamGuarantees.message(smallest, StreamGuarantees.broken(smallest, outcome), outcome));
        }
        if (CaseGenerator.coversTheDefault()) {
            assertEquals(List.of(), coverage.missing(), "the cases cover every shape and every kind of fault: " + coverage.counts());
        }
    }

    private static boolean breaks(CaseRunner runner, GeneratedCase generated) {
        try {
            return !StreamGuarantees.broken(generated, runner.run(generated)).isEmpty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
