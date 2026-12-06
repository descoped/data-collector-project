package io.descoped.dc.test.language;

import io.descoped.dc.test.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The documents of the features of the language, for the tests: where they are, the schema of their form, and the
 * check that a document is the one in the repository and has that form. A document is a golden file: with the system
 * property {@value StreamSnapshot#UPDATE_PROPERTY} set to {@code true}, or when the file does not exist, it is written
 * instead of compared, and a missing file fails the test once, so that a new document is read before it is committed.
 */
public final class LanguageDocuments {

    /**
     * The schema of a document, from the root of the repository.
     */
    public static final String SCHEMA = "docs/language/feature.schema.json";

    private LanguageDocuments() {
    }

    /**
     * The root of the repository: the first directory above the working directory that holds {@link #SCHEMA}.
     *
     * @return the directory
     * @throws IllegalStateException if no directory above holds it
     */
    public static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(SCHEMA))) {
                return dir;
            }
        }
        throw new IllegalStateException(SCHEMA + " not found above " + Path.of("").toAbsolutePath());
    }

    /**
     * The directory of the language's documents, {@code docs/language}.
     *
     * @return the directory
     */
    public static Path directory() {
        return repository().resolve("docs/language");
    }

    /**
     * The checker of {@link #SCHEMA}.
     *
     * @return the checker
     */
    public static JsonSchemaCheck schema() {
        return JsonSchemaCheck.of(read(repository().resolve(SCHEMA)));
    }

    /**
     * Checks that a document has the form of {@link #SCHEMA} and is the file, or writes the file.
     *
     * @param document the document, as dc writes it
     * @param file     the file
     */
    public static void assertDocument(String document, Path file) {
        List<String> errors = schema().errors(document);
        assertTrue(errors.isEmpty(), () -> file.getFileName() + " does not have the form of " + SCHEMA + ": " + errors);
        assertGolden(document, file);
    }

    /**
     * Compares a text with a golden file, or writes the file, as {@link LanguageDocuments} says.
     *
     * @param text the text
     * @param file the file
     */
    public static void assertGolden(String text, Path file) {
        try {
            boolean exists = Files.exists(file);
            if (Boolean.getBoolean(StreamSnapshot.UPDATE_PROPERTY) || !exists) {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.writeString(file, text, StandardCharsets.UTF_8);
                if (!exists) {
                    fail("Wrote the new file " + file + "; read it and run again");
                }
                return;
            }
            assertEquals(read(file), text, () -> file + " differs from the tables of the language; run the test with -D"
                    + StreamSnapshot.UPDATE_PROPERTY + "=true to write it, and read the difference");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A file of the repository, as UTF-8.
     *
     * @param file the file
     * @return its text
     */
    public static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
