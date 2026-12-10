package io.descoped.dc.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tests of a module run with a temporary directory of their own, {@code target/tmp}, which the root POM's
 * {@code tmpdir.argLine} gives the JVM; a module whose Surefire {@code argLine} leaves it out fails here.
 */
class TestTmpDirTest {

    @Test
    void thatATemporaryFileIsMadeInTheTargetOfTheModule() throws IOException {
        Path file = Files.createTempFile("tmpdir-", ".tmp");
        try {
            assertEquals(Path.of(System.getProperty("java.io.tmpdir")), file.getParent());
            Path directory = file.getParent().toAbsolutePath().normalize();
            assertTrue(directory.endsWith(Path.of("target", "tmp")), "the temporary directory: " + directory);
        } finally {
            Files.delete(file);
        }
    }
}
