package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.core.query.CompiledQueries;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A run that finds every query it evaluates in the table its worker compiled when it was built. The table comes from
 * the compile of the model, and a query the engine asks for that the compile missed is compiled at run time and
 * counted ({@link CompiledQueries#misses()}): the count must stay 0.
 */
final class CompiledRun {

    private CompiledRun() {
    }

    /**
     * Runs a worker, then asserts that the run found every query in its table.
     *
     * @param worker the worker
     */
    static void run(Worker worker) {
        worker.run();
        assertCompiledNothing(worker);
    }

    /**
     * Asserts that the runs of a worker compiled no query: each was in the table.
     *
     * @param worker the worker
     */
    static void assertCompiledNothing(Worker worker) {
        assertEquals(0, WorkerInternals.service(worker, CompiledQueries.class).misses(),
                "queries the run compiled because its table did not hold them");
    }
}
