package io.descoped.dc.collectors.tolltvinn;

import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the tests of the collector share: the origin of the feed its specifications name, their texts, as the server
 * takes them, and the folder of the golden files.
 */
public final class TollTvinn {

    /** The origin of Tolletaten's test API, which the specifications name. */
    public static final String ORIGIN = "https://api-test.toll.no";

    /** The golden files, a folder for each specification. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    /** The topic both specifications write to. */
    public static final String TOPIC = "tvinn-test";

    private TollTvinn() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code toll-tvinn-test}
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
     * Asserts that the topic of the case's store and its page topic are the golden files of a specification.
     *
     * @param engineCase the case
     * @param spec       the specification, whose folder of golden files is used
     * @throws InterruptedException when the test is interrupted
     */
    public static void assertGolden(SpecificationCase engineCase, String spec) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                GOLDEN.resolve(spec).resolve("stream.txt"));
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC + "-pages"),
                GOLDEN.resolve(spec).resolve("pages.txt"));
    }

    /**
     * Asserts that every request the feed got was a request of the feed's pages.
     *
     * @param requests the requests, each as its method and target
     */
    public static void assertOnlyFeedRequests(List<String> requests) {
        assertTrue(requests.stream().allMatch(request ->
                request.startsWith("GET /api/declaration/declaration-clearance-feed/atom?")), requests.toString());
    }
}
