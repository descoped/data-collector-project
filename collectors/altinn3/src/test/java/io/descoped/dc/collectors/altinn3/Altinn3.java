package io.descoped.dc.collectors.altinn3;

import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the tests of the collector share: the origin of the platform its specification names, the texts of its
 * specifications, as the server takes them, and the folder of the golden files.
 */
public final class Altinn3 {

    /** The origin of Altinn 3's test platform (tt02), which the specification names. */
    public static final String ORIGIN = "https://platform.tt02.altinn.no";

    /** The golden files, a folder for each specification. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    /** The topic the specification writes to. */
    public static final String TOPIC = "altinn-test";

    private Altinn3() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code altinn3-test}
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
     * Asserts that the topic of the case's store is the golden stream of a specification. The page topic is not held.
     *
     * @param engineCase the case
     * @param spec       the specification, whose folder of golden files is used
     * @throws InterruptedException when the test is interrupted
     */
    public static void assertGolden(SpecificationCase engineCase, String spec) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                GOLDEN.resolve(spec).resolve("stream.txt"));
    }
}
