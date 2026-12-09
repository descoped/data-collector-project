package io.descoped.dc.collectors.freg;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * The specifications of this collector, as text: a file of its {@code specs} folder, the same file its golden runs
 * replay and its tests against the source run, or a text of the test's own. Each is read into its model, as the server
 * reads the body of {@code PUT /tasks}; a text with a diagnostic fails the test.
 */
public final class Specifications {

    /**
     * The folder of the collector's specifications; the tests run in the collector's folder.
     */
    static final Path SPECS = Path.of("specs");

    // the read-ahead each specification is run with, the task setting it was a line of its text before; a
    // specification not named reads no page ahead
    static final Map<String, Integer> READ_AHEAD = Map.ofEntries(
            Map.entry("ske-freg-bulk-uttrekk", 100_000),
            Map.entry("ske-freg-brsv-bulk-uttrekk", 100_000),
            Map.entry("ske-freg-konsument-test", 1500),
            Map.entry("ske-freg-brsv-konsument-test", 1500),
            Map.entry("ske-freg-playground", 1500));

    private Specifications() {
    }

    /**
     * The model of a specification of the collector.
     *
     * @param name the specification's name, without {@code -spec.dc}
     * @return the model
     */
    public static Specification load(String name) {
        return read(name + "-spec.dc", text(name));
    }

    /**
     * The text of a specification of the collector, as a caller sends it to the server.
     *
     * @param name the specification's name, without {@code -spec.dc}
     * @return the text
     */
    public static String text(String name) {
        try {
            return Files.readString(SPECS.resolve(name + "-spec.dc"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The model of a text.
     *
     * @param file the name of the text, for its diagnostics
     * @param text the text of a specification
     * @return the model
     */
    public static Specification read(String file, String text) {
        ReadResult read = SpecificationReader.read(file, text);
        if (read.hasErrors()) {
            throw new IllegalStateException(file + " has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }

    /**
     * Gives a worker the task settings of a specification, and an entry limit of the test's own.
     *
     * @param builder the worker's builder
     * @param name    the specification's name
     * @param limit   the test's entry limit, or {@code null} for none
     * @return the builder
     */
    static Worker.WorkerBuilder apply(Worker.WorkerBuilder builder, String name, Integer limit) {
        if (limit != null) {
            builder.stopAtNumberOfIterations(limit);
        }
        Integer readAhead = READ_AHEAD.get(name);
        if (readAhead != null) {
            builder.readAhead(readAhead);
        }
        return builder;
    }
}
