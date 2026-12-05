package io.descoped.dc.core;

import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.query.CompiledQueries;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A run that finds every text and query it evaluates in the tables its worker compiled when it was built. The tables
 * come from the compile of the model, and a text or a query the engine asks for that the compile missed is compiled at
 * run time and counted ({@link CompiledTexts#misses()}, {@link CompiledQueries#misses()}): the count must stay 0.
 */
final class CompiledRun {

    private CompiledRun() {
    }

    /**
     * Runs a worker, then asserts that the run found every text and query in its tables.
     *
     * @param worker the worker
     */
    static void run(Worker worker) {
        worker.run();
        assertCompiledNothing(worker);
    }

    /**
     * Asserts that the runs of a worker compiled no text and no query: each was in the tables.
     *
     * @param worker the worker
     */
    static void assertCompiledNothing(Worker worker) {
        assertEquals(0, worker.services().get(CompiledTexts.class).misses(),
                "texts the run compiled because its table did not hold them");
        assertEquals(0, worker.services().get(CompiledQueries.class).misses(),
                "queries the run compiled because its table did not hold them");
    }
}
