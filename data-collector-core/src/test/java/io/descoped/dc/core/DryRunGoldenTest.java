package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.core.executor.DryRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/*
 * The dry run of a real example's page against the answer its golden run's recorded source gives for that page: the
 * items, their positions and what each stores are what the golden run published for the page (its golden stream, in
 * src/test/resources/golden), and the page document the dry run says it keeps is the golden run's.
 */
class DryRunGoldenTest {

    static final Path RECORDED = Path.of("src/test/resources/recorded");
    static final Path GOLDEN = BrregGoldenRunTest.GOLDEN;
    static final ObjectMapper MAPPER = new ObjectMapper();

    // what a golden stream holds for a position: each content as "key sha256:... n bytes"
    static Map<String, List<String>> golden(String specification, String file) throws IOException {
        Map<String, List<String>> positions = new LinkedHashMap<>();
        List<String> contents = null;
        for (String line : Files.readAllLines(GOLDEN.resolve(specification).resolve(file))) {
            if (line.startsWith("position ")) {
                contents = new ArrayList<>();
                positions.put(line.substring("position ".length()), contents);
            } else if (line.startsWith("  content ") && contents != null) {
                contents.add(line.substring("  content ".length()));
            }
        }
        return positions;
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // the recorded answer of a request target
    static DryRun.SavedResponse recorded(String recording, String target) throws IOException {
        Path directory = RECORDED.resolve(recording);
        for (JsonNode answer : MAPPER.readTree(directory.resolve("recording.json").toFile())) {
            if (answer.get("target").asText().equals(target)) {
                Map<String, List<String>> headers = new LinkedHashMap<>();
                answer.get("headers").properties().forEach(header -> {
                    List<String> values = new ArrayList<>();
                    header.getValue().forEach(value -> values.add(value.asText()));
                    headers.put(header.getKey(), values);
                });
                return new DryRun.SavedResponse(answer.get("status").asInt(), headers,
                        Files.readAllBytes(directory.resolve(answer.get("body").asText())));
            }
        }
        throw new IllegalArgumentException("no recorded answer for " + target);
    }

    static Map<String, List<String>> dryRunContents(DryRun.Result result) {
        Map<String, List<String>> positions = new LinkedHashMap<>();
        for (DryRun.Item item : result.items()) {
            positions.put(item.position(), item.stored().stream()
                    .map(stored -> stored.key() + " sha256:" + stored.sha256() + " " + stored.size() + " bytes")
                    .toList());
        }
        return positions;
    }

    // page 0 of enhetsregisteret-test: the first 20 positions of its golden stream, and its page document
    @Test
    @Timeout(60)
    void thatThePageOfEnhetsregisteretIsWhatItsGoldenRunPublished() throws IOException {
        DryRun.Result result = DryRun.run(SpecificationSource.model(
                SpecificationSource.REPOSITORY.resolve("examples/specs/enhetsregisteret-test-spec.dc")), "enheter",
                recorded("brreg-enheter", "/enhetsregisteret/api/enheter/?page=0&size=20"), Map.of(), Map.of(), Map.of());

        assertNull(result.failure(), result.failure());
        assertEquals("https://data.brreg.no/enhetsregisteret/api/enheter/?page=0&size=20", result.request().url());
        Map<String, List<String>> golden = golden("enhetsregisteret-test", "stream.txt");
        Map<String, List<String>> firstPage = new LinkedHashMap<>();
        golden.entrySet().stream().limit(20).forEach(entry -> firstPage.put(entry.getKey(), entry.getValue()));
        assertEquals(firstPage, dryRunContents(result));
        assertEquals(1L, result.next(), "the next page, a number");
        assertEquals(Boolean.FALSE, result.ends());

        Map<String, List<String>> pages = golden("enhetsregisteret-test", "pages.txt");
        // the first page record: the records before it are the feed's pass
        List<String> pageEntry = pages.entrySet().stream().filter(entry -> entry.getKey().contains("\"kind\":\"page\""))
                .findFirst().orElseThrow().getValue();
        // the golden mark without what only a run knows: where the stream was, the positions the page released, and
        // the state of every key
        ObjectNode mark = (ObjectNode) MAPPER.readTree(pageEntry.getFirst().substring("mark ".length()));
        mark.remove(List.of("layout", "streamAt", "last", "released", "state"));
        assertEquals(mark.toString(), result.keptPage(), "the first page's mark in the golden run's page topic");
        String pageContent = pageEntry.get(1);
        byte[] body = Files.readAllBytes(RECORDED.resolve("brreg-enheter/page-0.json"));
        assertEquals("page sha256:" + sha256(body) + " " + body.length + " bytes", pageContent,
                "the page the dry run keeps is the golden run's page document");
    }

    // the item stream of enhetsregisteret-download, read from the gzip file the source sends: its golden stream
    @Test
    @Timeout(60)
    void thatTheDownloadOfEnhetsregisteretIsWhatItsGoldenRunPublished() throws IOException {
        DryRun.Result result = DryRun.run(SpecificationSource.model(
                SpecificationSource.REPOSITORY.resolve("examples/specs/enhetsregisteret-download-spec.dc")), "enheter-download",
                recorded("brreg-download", "/enhetsregisteret/api/enheter/lastned"), Map.of(), Map.of(), Map.of());

        assertNull(result.failure(), result.failure());
        assertEquals(golden("enhetsregisteret-download", "stream.txt"), dryRunContents(result));
        assertNull(result.ends());
        assertNull(result.keptPage());
    }
}
