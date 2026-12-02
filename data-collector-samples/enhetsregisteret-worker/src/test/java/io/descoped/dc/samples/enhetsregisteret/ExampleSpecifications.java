package io.descoped.dc.samples.enhetsregisteret;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/*
 * The live tests run the example specifications in examples/specs, the same files core's golden runs replay
 * (BrregGoldenRunTest), so the example, the live run and the recording cannot drift apart.
 */
final class ExampleSpecifications {

    private ExampleSpecifications() {
    }

    static SpecificationBuilder load(String name) {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("examples").resolve("specs").resolve(name + "-spec.json");
            if (Files.isRegularFile(file)) {
                try {
                    return Specification.deserialize(Files.readString(file));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        throw new IllegalStateException("examples/specs/" + name + "-spec.json not found above " + Path.of("").toAbsolutePath());
    }
}
