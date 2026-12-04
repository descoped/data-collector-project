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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Where a golden run, and every other test of an example, takes its specification from: the text of the example, in
 * {@code examples/specs}, or the server's {@code page-test.dc}, read into the model, and for a test of today's nodes
 * lowered to them.
 */
public final class SpecificationSource {

    /**
     * The example specifications.
     */
    public static final Path EXAMPLES = BrregGoldenRunTest.REPOSITORY.resolve("examples/specs");

    /**
     * The specification the server ships as its example task.
     */
    public static final Path PAGE_TEST =
            BrregGoldenRunTest.REPOSITORY.resolve("data-collector-server/src/main/resources/worker.config/page-test.dc");

    private SpecificationSource() {
    }

    /**
     * The 15 example specifications: every {@code examples/specs/*.dc} and the server's {@code page-test.dc}, sorted
     * by file name.
     *
     * @return the files
     */
    public static List<Path> documents() {
        List<Path> documents;
        try (Stream<Path> files = Files.list(EXAMPLES)) {
            documents = new ArrayList<>(files.filter(file -> file.toString().endsWith(".dc")).toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        documents.add(PAGE_TEST);
        documents.sort(Comparator.comparing(file -> file.getFileName().toString()));
        return List.copyOf(documents);
    }

    /**
     * The model of an example specification, which a worker runs on the engine the development switch
     * {@code dc.engine} picks.
     *
     * @param name the example's name, without {@code -spec}
     * @return the model
     */
    public static io.descoped.dc.api.model.Specification example(String name) {
        return model(EXAMPLES.resolve(name + "-spec.dc"));
    }

    /**
     * The model of the specification the server ships as its example task.
     *
     * @return the model
     */
    public static io.descoped.dc.api.model.Specification pageTest() {
        return model(PAGE_TEST);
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

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
