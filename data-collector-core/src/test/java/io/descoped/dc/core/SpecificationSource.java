package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.core.lower.LoweredSpecification;
import io.descoped.dc.core.lower.Lowering;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Where a golden run takes its specification from: the JSON example, read by the JSON reader, or the text of the same
 * example (the documents of data-collector-dsl), read into the model and lowered to the engine's nodes. A run gives
 * the same golden files from both.
 */
public enum SpecificationSource {

    /**
     * The JSON example, in {@code examples/specs}, or the server's {@code page-test.json}.
     */
    JSON,

    /**
     * The text of the example, in data-collector-dsl's documents, read and lowered.
     */
    TEXT;

    /**
     * The documents: the text of each example.
     */
    public static final Path DOCUMENTS =
            BrregGoldenRunTest.REPOSITORY.resolve("data-collector-dsl/src/test/resources/documents");

    /**
     * The golden dumps of the JSON examples, in data-collector-api.
     */
    public static final Path MODEL_DUMPS =
            BrregGoldenRunTest.REPOSITORY.resolve("data-collector-api/src/test/resources/model");

    /**
     * An example specification.
     *
     * @param name the example's name, without {@code -spec}
     * @return the specification
     */
    public Specification example(String name) {
        return this == JSON
                ? json(BrregGoldenRunTest.REPOSITORY.resolve("examples/specs/" + name + "-spec.json"))
                : lowered(DOCUMENTS.resolve(name + "-spec.dc"));
    }

    /**
     * The specification the server ships as its example task.
     *
     * @return the specification
     */
    public Specification pageTest() {
        return this == JSON
                ? json(BrregGoldenRunTest.REPOSITORY.resolve(
                        "data-collector-server/src/main/resources/worker.config/page-test.json"))
                : lowered(DOCUMENTS.resolve("page-test.dc"));
    }

    /**
     * The model of a document, read from its text; a document with a diagnostic fails the test with it.
     *
     * @param document the file of the document
     * @return the model
     */
    public static io.descoped.dc.api.model.Specification model(Path document) {
        ReadResult read = SpecificationReader.read(document.getFileName().toString(), read(document));
        if (read.hasErrors()) {
            fail("the document has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }

    /**
     * A document read into the model and lowered; the test fails when the reading, the checks on the model or the
     * lowering give a diagnostic, an error or a warning.
     *
     * @param document the document
     * @return the specification
     */
    public static Specification lowered(Path document) {
        LoweredSpecification lowered = Lowering.lower(model(document));
        if (!lowered.diagnostics().isEmpty()) {
            fail("the lowering has diagnostics:\n" + lowered.diagnostics().stream().map(String::valueOf)
                    .collect(Collectors.joining("\n")));
        }
        return lowered.specification();
    }

    private static Specification json(Path file) {
        return Specification.deserialize(read(file)).end();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
