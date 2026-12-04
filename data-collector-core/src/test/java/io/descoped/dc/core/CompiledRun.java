package io.descoped.dc.core;

import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.query.CompiledQueries;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A run that finds every text and query it evaluates in the tables its worker compiled when it was built. On the
 * engine that runs the model the tables come from the compile of the model, and a text or a query the engine asks for
 * that the compile missed is compiled at run time and counted ({@link CompiledTexts#misses()},
 * {@link CompiledQueries#misses()}): the count must stay 0. Today's engine compiles some texts at run time by design
 * (the until of a paginate, the split of a {@code ForEach}), so the count is not asserted there.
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
     * On the engine that runs the model, asserts that the runs of a worker compiled no text and no query: each was in
     * the tables.
     *
     * @param worker the worker
     */
    static void assertCompiledNothing(Worker worker) {
        if (!EngineCase.onTheModelEngine()) {
            return;
        }
        assertEquals(0, worker.context().services().get(CompiledTexts.class).misses(),
                "texts the run compiled because its table did not hold them");
        assertEquals(0, worker.context().services().get(CompiledQueries.class).misses(),
                "queries the run compiled because its table did not hold them");
    }
}
