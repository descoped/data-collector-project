package io.descoped.dc.core;

import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Where a golden run, and every other test of an example, takes its specification from: the text of the example, in
 * {@code src/test/specs}, or the server's {@code page-test.dc}, read into the model.
 */
public final class SpecificationSource {

    /**
     * The repository root: the nearest directory above the working directory that has the Maven wrapper's
     * {@code .mvn/wrapper/maven-wrapper.properties}, which only the root has.
     */
    public static final Path REPOSITORY = repository();

    /**
     * The example specifications, which core's golden runs run.
     */
    public static final Path SPECS = Path.of("src/test/specs");

    /**
     * The specification the server's tests run against the event feed of dc's tests ({@code EventFeed}).
     */
    public static final Path PAGE_TEST = REPOSITORY.resolve("data-collector-server/src/test/resources/page-test.dc");

    private SpecificationSource() {
    }

    private static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(".mvn/wrapper/maven-wrapper.properties"))) {
                return dir;
            }
        }
        throw new IllegalStateException(".mvn/wrapper/maven-wrapper.properties not found above "
                + Path.of("").toAbsolutePath());
    }

    /**
     * The example specifications: every {@code src/test/specs/*.dc} and the server's {@code page-test.dc}, sorted by
     * file name.
     *
     * @return the files
     */
    public static List<Path> documents() {
        List<Path> documents;
        try (Stream<Path> files = Files.list(SPECS)) {
            documents = new ArrayList<>(files.filter(file -> file.toString().endsWith(".dc")).toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        documents.add(PAGE_TEST);
        documents.sort(Comparator.comparing(file -> file.getFileName().toString()));
        return List.copyOf(documents);
    }

    /**
     * The model of an example specification.
     *
     * @param name the example's name, without {@code -spec}
     * @return the model
     */
    public static io.descoped.dc.api.model.Specification example(String name) {
        return model(SPECS.resolve(name + "-spec.dc"));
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

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
