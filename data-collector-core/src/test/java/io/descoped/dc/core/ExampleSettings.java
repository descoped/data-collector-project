package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;

import java.util.Map;

/**
 * The task settings each example of {@code src/test/specs}, and the server's {@code page-test.dc}, is run with by its
 * golden runs: the read-ahead that was a line of its text before it became a setting of the task
 * ({@code PUT /tasks?read-ahead=…}). A golden run gives it to its worker, so it runs as it did; no example has a limit
 * of its own.
 */
final class ExampleSettings {

    // the read-ahead of each example's feed; an example not named reads no page ahead
    static final Map<String, Integer> READ_AHEAD = Map.of("page-test", 5);

    private ExampleSettings() {
    }

    /**
     * Gives a worker the settings of an example, and an entry limit of the test's own.
     *
     * @param builder the worker's builder
     * @param example the example's name
     * @param limit   the test's entry limit, or {@code null} for none
     * @return the builder
     */
    static Worker.WorkerBuilder apply(Worker.WorkerBuilder builder, String example, Integer limit) {
        if (limit != null) {
            builder.stopAtNumberOfIterations(limit);
        }
        Integer readAhead = READ_AHEAD.get(example);
        if (readAhead != null) {
            builder.readAhead(readAhead);
        }
        return builder;
    }
}
