package io.descoped.dc.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The temporary files a run leaves behind, as a caller can see them: a streamed response ({@code json-items},
 * {@code xml-items}) goes to a file in the temporary directory, which the engine deletes (inventory K1, X4). A test
 * takes a snapshot of the directory before its run, finds the new files that hold the body it served, and deletes
 * them, so it never adds to the directory. The directory is the module's own ({@code target/tmp}), and only a file
 * that is new, is named as a temporary file is, and holds exactly the body the test served is counted or deleted.
 */
final class LeftBehindFiles {

    // a file Files.createTempFile names: a random UUID, digits and .tmp
    private static final Pattern TEMP_FILE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}[0-9]*\\.tmp");

    private LeftBehindFiles() {
    }

    /**
     * The files in the temporary directory now.
     *
     * @return the files
     */
    static Set<Path> snapshot() {
        try (Stream<Path> files = Files.list(directory())) {
            return files.collect(Collectors.toSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The files of the temporary directory that are not in the snapshot, are named as a temporary file is, and hold
     * exactly the bytes given.
     *
     * @param before the snapshot
     * @param body   the body the test served
     * @return the files
     */
    static List<Path> holding(Set<Path> before, byte[] body) {
        try (Stream<Path> files = Files.list(directory())) {
            return files
                    .filter(file -> !before.contains(file))
                    .filter(file -> TEMP_FILE.matcher(file.getFileName().toString()).matches())
                    .filter(file -> holds(file, body))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Deletes the files.
     *
     * @param files the files
     */
    static void delete(List<Path> files) {
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /**
     * Deletes the new files that hold the bytes given, as {@link #holding} finds them.
     *
     * @param before the snapshot
     * @param body   the body the test served
     */
    static void deleteHolding(Set<Path> before, byte[] body) {
        delete(holding(before, body));
    }

    private static Path directory() {
        return Path.of(System.getProperty("java.io.tmpdir"));
    }

    private static boolean holds(Path file, byte[] body) {
        try {
            return Files.isRegularFile(file) && Files.size(file) == body.length && Arrays.equals(Files.readAllBytes(file), body);
        } catch (IOException | UncheckedIOException _) {
            // a file another process deletes or does not let us read is not this test's
            return false;
        }
    }
}
