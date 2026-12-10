package io.descoped.dc.testkit.golden;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * A golden file: a text a test writes from what it checks, compared with the file kept beside the code. With the
 * system property {@value #UPDATE_PROPERTY} set to {@code true}, or when the file does not exist, the file is written
 * instead of compared, and a file that did not exist fails the test once, so that a new file is read before it is
 * committed. Every golden test of dc and of a plug-in reads the same property, so a build run with it writes them all;
 * name the test to write only its files.
 */
public final class Golden {

    /**
     * The system property that writes the golden files instead of comparing them.
     */
    public static final String UPDATE_PROPERTY = "golden.update";

    private Golden() {
    }

    /**
     * Compares a text with a golden file, or writes the file, as {@link Golden} says.
     *
     * @param text the text
     * @param file the file
     */
    public static void assertGolden(String text, Path file) {
        try {
            boolean exists = Files.exists(file);
            if (Boolean.getBoolean(UPDATE_PROPERTY) || !exists) {
                Path parent = file.toAbsolutePath().getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(file, text, StandardCharsets.UTF_8);
                if (!exists) {
                    fail("Wrote the new file " + file + "; read it and run again");
                }
                return;
            }
            assertEquals(read(file), text, () -> file + " differs from what the test writes; run the test with -D"
                    + UPDATE_PROPERTY + "=true to write it, and read the difference");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A file, as UTF-8.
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
