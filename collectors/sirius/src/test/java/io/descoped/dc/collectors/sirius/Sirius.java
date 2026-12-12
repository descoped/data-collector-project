package io.descoped.dc.collectors.sirius;

import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the tests of the collector share: the origin of Sirius its specification names, the texts of its
 * specifications, as the server takes them, and the folder of the golden files.
 */
public final class Sirius {

    /** The origin of Sirius the specification names. */
    public static final String ORIGIN = "https://api-at.sits.no";

    /** The golden files, a folder for each specification and event. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    private Sirius() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code ske-sirius-person}
     * @return the text
     */
    public static String spec(String name) {
        try {
            return Files.readString(Path.of("specs").resolve(name + "-spec.dc"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Asserts that a topic of the case's store is its golden file.
     *
     * @param engineCase the case
     * @param topic      the topic
     * @param folder     the folder of golden files, such as {@code ske-sirius-person-fastsatt}
     * @param file       the golden file, such as {@code stream.txt}
     * @throws InterruptedException when the test is interrupted
     */
    public static void assertGolden(SpecificationCase engineCase, String topic, String folder, String file)
            throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), topic),
                GOLDEN.resolve(folder).resolve(file));
    }
}
