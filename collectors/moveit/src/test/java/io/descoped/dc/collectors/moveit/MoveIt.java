package io.descoped.dc.collectors.moveit;

import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the tests of the collector share: the origin of the MOVEit Transfer server its specification names, the texts
 * of its specifications, as the server takes them, and the folder of the golden files.
 */
public final class MoveIt {

    /** The origin of the MOVEit Transfer server the specification names. */
    public static final String ORIGIN = "https://moveitapitest.ssb.no";

    /** The golden files, a folder for each specification. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    private MoveIt() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code moveit-test}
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
     * @param spec       the specification, whose folder of golden files is used
     * @param file       the golden file, such as {@code stream.txt}
     * @throws InterruptedException when the test is interrupted
     */
    public static void assertGolden(SpecificationCase engineCase, String topic, String spec, String file)
            throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), topic), GOLDEN.resolve(spec).resolve(file));
    }
}
