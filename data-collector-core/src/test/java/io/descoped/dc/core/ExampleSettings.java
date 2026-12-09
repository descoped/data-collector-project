package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;

import java.util.Map;

/**
 * The task settings each example of {@code examples/specs} is run with by its golden runs: the read-ahead and the
 * entry limit that were lines of its text before they became settings of the task ({@code PUT /tasks?read-ahead=…
 * &limit=…}). A golden run gives them to its worker, so it runs as it did.
 */
final class ExampleSettings {

    // the read-ahead of each example's feed; an example not named reads no page ahead
    static final Map<String, Integer> READ_AHEAD = Map.of(
            "page-test", 5,
            "enhetsregisteret-test", 30,
            "enhetsregisteret-updates", 30);

    // the entry limit of each example; an example not named has none
    static final Map<String, Integer> LIMIT = Map.of("enhetsregisteret-test", 499);

    private ExampleSettings() {
    }

    /**
     * Gives a worker the settings of an example, and an entry limit of the test's own, which wins over the example's,
     * as a worker's limit won over the limit of the text.
     *
     * @param builder the worker's builder
     * @param example the example's name
     * @param limit   the test's entry limit, or {@code null} for the example's
     * @return the builder
     */
    static Worker.WorkerBuilder apply(Worker.WorkerBuilder builder, String example, Integer limit) {
        Integer entries = limit != null ? limit : LIMIT.get(example);
        if (entries != null) {
            builder.stopAtNumberOfIterations(entries);
        }
        Integer readAhead = READ_AHEAD.get(example);
        if (readAhead != null) {
            builder.readAhead(readAhead);
        }
        return builder;
    }
}
