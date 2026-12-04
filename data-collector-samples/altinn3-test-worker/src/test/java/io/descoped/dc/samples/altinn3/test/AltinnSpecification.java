package io.descoped.dc.samples.altinn3.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/*
 * The text of examples/specs/altinn3-test-spec.dc, the specification these tests build in Java, which the tests that
 * start a server send as the body of PUT /tasks.
 */
final class AltinnSpecification {

    private AltinnSpecification() {
    }

    static String text() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("examples").resolve("specs").resolve("altinn3-test-spec.dc");
            if (Files.isRegularFile(file)) {
                try {
                    return Files.readString(file);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        throw new IllegalStateException("examples/specs/altinn3-test-spec.dc not found above " + Path.of("").toAbsolutePath());
    }
}
