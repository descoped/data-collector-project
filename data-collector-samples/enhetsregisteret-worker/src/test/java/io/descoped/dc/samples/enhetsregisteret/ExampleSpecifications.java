package io.descoped.dc.samples.enhetsregisteret;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/*
 * The live tests run the example specifications in examples/specs, the same files core's golden runs replay
 * (BrregGoldenRunTest), so the example, the live run and the recording cannot drift apart. Each is read into its
 * model, as the server reads the body of PUT /tasks.
 */
final class ExampleSpecifications {

    private ExampleSpecifications() {
    }

    static Specification load(String name) {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("examples").resolve("specs").resolve(name + "-spec.dc");
            if (Files.isRegularFile(file)) {
                ReadResult read = SpecificationReader.read(file.getFileName().toString(), text(file));
                if (read.hasErrors()) {
                    throw new IllegalStateException(file + " has diagnostics: " + read.diagnostics());
                }
                return read.specification();
            }
        }
        throw new IllegalStateException("examples/specs/" + name + "-spec.dc not found above " + Path.of("").toAbsolutePath());
    }

    private static String text(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
