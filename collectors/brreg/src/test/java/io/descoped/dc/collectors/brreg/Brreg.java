package io.descoped.dc.collectors.brreg;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.TriedPage;
import io.descoped.dc.testkit.simulator.RecordedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.stream.StreamSnapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the tests of the collector share: the texts of its specifications, as the server takes them, the answers
 * recorded from Enhetsregisteret ({@code src/test/recording/record-brreg.py}; sole proprietorships redacted), and the
 * folder of the golden files.
 */
public final class Brreg {

    /** The origin of Enhetsregisteret's API. */
    public static final String ORIGIN = "https://data.brreg.no";

    /** The recorded answers, a folder each. */
    public static final Path RECORDED = Path.of("src/test/resources/recorded");

    /** The golden files, a folder for each specification. */
    public static final Path GOLDEN = Path.of("src/test/resources/golden");

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String POSITION = "position ";
    private static final String CONTENT = "  content ";

    private Brreg() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code enhetsregisteret-test}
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
     * A recording of Enhetsregisteret, which answers for its origin.
     *
     * @param name the recording's folder under {@link #RECORDED}, such as {@code enhetsregisteret-enheter}
     * @return the source
     */
    public static RecordedSource recording(String name) {
        return RecordedSource.of(RECORDED.resolve(name), ORIGIN);
    }

    /**
     * The iteration limit that publishes k whole pages of 20 units and stops at the first unit of the next page: the
     * limit counts each page and each entry, so 21 * k publishes k pages, then fetches page k + 1 and cuts it before
     * its first entry.
     *
     * @param k the pages
     * @return the limit
     */
    public static int pages(int k) {
        return 21 * k;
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

    /**
     * The recorded answer of a request target, as a dry run is given it.
     *
     * @param recording the recording's folder under {@link #RECORDED}
     * @param target    the request's path and query, as recorded
     * @return the answer
     */
    public static Answer answer(String recording, String target) {
        Path folder = RECORDED.resolve(recording);
        try {
            for (JsonNode exchange : MAPPER.readTree(folder.resolve(RecordedSource.RECORDING).toFile())) {
                if (exchange.get("target").asText().equals(target)) {
                    return new Answer(exchange.get("status").asInt(),
                            exchange.get("headers").get("Content-Type").get(0).asText(),
                            Files.readAllBytes(folder.resolve(exchange.get("body").asText())), Duration.ZERO);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new IllegalArgumentException("no recorded answer for " + target);
    }

    /**
     * What a golden stream holds for each position: each content as {@code key sha256:... n bytes}, a page record's
     * mark as {@code mark {...}}, in stream order.
     *
     * @param spec the specification, whose folder of golden files is used
     * @param file the golden file
     * @return the contents by position
     */
    public static Map<String, List<String>> golden(String spec, String file) {
        Map<String, List<String>> positions = new LinkedHashMap<>();
        List<String> contents = null;
        try {
            for (String line : Files.readAllLines(GOLDEN.resolve(spec).resolve(file))) {
                if (line.startsWith(POSITION)) {
                    contents = new ArrayList<>();
                    positions.put(line.substring(POSITION.length()), contents);
                } else if (line.startsWith(CONTENT) && contents != null) {
                    contents.add(line.substring(CONTENT.length()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return positions;
    }

    /**
     * What a tried page would store for each position, in the form of a golden stream: each content as
     * {@code key sha256:... n bytes}.
     *
     * @param page the tried page
     * @return the contents by position
     */
    public static Map<String, List<String>> contents(TriedPage page) {
        Map<String, List<String>> positions = new LinkedHashMap<>();
        for (TriedPage.Item item : page.items()) {
            positions.put(item.position(), item.stored().entrySet().stream()
                    .map(stored -> content(stored.getKey(), stored.getValue().getBytes(StandardCharsets.UTF_8)))
                    .toList());
        }
        return positions;
    }

    /**
     * A content in the form of a golden stream.
     *
     * @param key   the content's key
     * @param bytes the content
     * @return {@code key sha256:... n bytes}
     */
    public static String content(String key, byte[] bytes) {
        try {
            return key + " sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                    + " " + bytes.length + " bytes";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
