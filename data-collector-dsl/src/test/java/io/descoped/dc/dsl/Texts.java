package io.descoped.dc.dsl;


import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What the tests share: the test files and the example specifications, a parse that must succeed, the diagnostics as
 * text, and the golden files. A missing golden file is written and the test fails once, so a new file is read before
 * it is committed; run with {@code -Dgolden.update=true} to rewrite the golden files after a deliberate change, and
 * read their diff.
 */
final class Texts {

    static final Path RESOURCES = Path.of("src/test/resources");
    static final Path DIAGNOSTICS = RESOURCES.resolve("diagnostics");
    /**
     * The repository root: the nearest directory above the working directory that has the Maven wrapper's
     * {@code .mvn/wrapper/maven-wrapper.properties}, which only the root has.
     */
    static final Path REPOSITORY = repository();
    /** The specifications core's golden runs run, which show what dc can do. */
    static final Path SPECS = REPOSITORY.resolve("data-collector-core/src/test/specs");
    /** The specification the server's tests run against the test server's event feed. */
    static final Path PAGE_TEST = REPOSITORY.resolve("data-collector-server/src/test/resources/page-test.dc");
    private static final String UPDATE_PROPERTY = "golden.update";
    private static final String DC = ".dc";

    private Texts() {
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
     * The example specifications: every {@code *.dc} of core's {@code src/test/specs} and the server's
     * {@code page-test.dc}, sorted by file name.
     */
    static List<Path> documents() {
        List<Path> documents = new ArrayList<>(files(SPECS, DC));
        documents.add(PAGE_TEST);
        documents.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return List.copyOf(documents);
    }

    /** The files of a directory with the extension, sorted. */
    static List<Path> files(Path directory, String extension) {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(path -> path.toString().endsWith(extension)).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A file's name without its extension. */
    static String name(Path file) {
        String name = file.getFileName().toString();
        return name.substring(0, name.lastIndexOf('.'));
    }

    static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parses a text that must have no mistake, and checks that it formats ({@link FormatCheck}). */
    static ParseResult valid(String text) {
        ParseResult result = SpecificationParser.parse("test.dc", text);
        if (result.hasErrors()) {
            fail("the text has mistakes:\n" + diagnostics(result) + "\n" + text);
        }
        FormatCheck.assertFormats(text, result.tree());
        return result;
    }

    /** The diagnostics, one per line: line:column [start-end] code: message. */
    static String diagnostics(ParseResult result) {
        return result.diagnostics().stream().map(Texts::line).collect(Collectors.joining("\n"));
    }

    static String line(SyntaxDiagnostic diagnostic) {
        return diagnostic.span().line() + ":" + diagnostic.span().column() + " [" + diagnostic.span().start()
                + "-" + diagnostic.span().end() + "] " + diagnostic.code() + ": " + diagnostic.message();
    }

    static void assertGolden(String actual, Path goldenFile) {
        try {
            boolean exists = Files.exists(goldenFile);
            if (Boolean.getBoolean(UPDATE_PROPERTY) || !exists) {
                Files.createDirectories(goldenFile.toAbsolutePath().getParent());
                Files.writeString(goldenFile, actual, StandardCharsets.UTF_8);
                if (!exists) {
                    fail("Wrote the new golden file " + goldenFile + "; check it and run again");
                }
                return;
            }
            assertEquals(Files.readString(goldenFile, StandardCharsets.UTF_8), actual, "differs from " + goldenFile);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
