package io.descoped.dc.samples;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The specifications the samples run, as text: an example in {@code examples/specs}, the same file core's golden runs
 * replay, so that an example and its sample cannot drift apart, or a text of the test's own. Each is read into its
 * model, as the server reads the body of {@code PUT /tasks}; a text with a diagnostic fails the test.
 */
public final class ExampleSpecifications {

    private ExampleSpecifications() {
    }

    /**
     * The model of an example.
     *
     * @param name the example's name, without {@code -spec.dc}
     * @return the model
     */
    public static Specification load(String name) {
        return read(name + "-spec.dc", text(name));
    }

    /**
     * The text of an example, as a caller sends it to the server.
     *
     * @param name the example's name, without {@code -spec.dc}
     * @return the text
     */
    public static String text(String name) {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("examples").resolve("specs").resolve(name + "-spec.dc");
            if (Files.isRegularFile(file)) {
                try {
                    return Files.readString(file);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        throw new IllegalStateException("examples/specs/" + name + "-spec.dc not found above " + Path.of("").toAbsolutePath());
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
}
