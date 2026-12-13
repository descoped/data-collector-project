package io.descoped.dc.testkit.stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.testkit.golden.Golden;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What a run published to a topic, as text that can be compared with a golden file: one block per message, in stream
 * order, with the position, each content key with the SHA-256 and length of its content, and the manifest entries
 * (from the store's manifest, or from a {@code manifest.json} content that is not encrypted); the mark of a record of
 * a page topic ({@code mark}) is shown as its JSON, when it is not encrypted.
 * Values that differ between runs are masked: correlation ids, request durations, the {@code date} response header,
 * the version in dc's own {@code User-Agent} ({@code data-collector/*}), and in a mark where the stream was when its
 * record was written ({@code streamAt}, and the {@code streamAt}, {@code since}, {@code passAt} and {@code overlap}
 * of each key of its state), which a run that resumes
 * counts from its own start, with the length of the mark in its manifest entry. Message ids are not printed.
 */
public final class StreamSnapshot {

    /**
     * The system property that makes {@link #assertGolden(String, Path)} write the golden file instead of comparing.
     */
    public static final String UPDATE_PROPERTY = Golden.UPDATE_PROPERTY;

    private static final String MANIFEST_KEY = "manifest.json";
    private static final String MARK_KEY = "mark";
    private static final String CONTENT_LENGTH = "content-length";
    private static final Set<String> MASKED_METADATA = Set.of("correlation-id", "request-duration-nano-time");
    private static final Set<String> MASKED_HEADERS = Set.of("date");
    private static final String USER_AGENT = "user-agent";
    private static final String DC_AGENT = "data-collector/";
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private StreamSnapshot() {
    }

    /**
     * Reads a topic from its start until no message arrives within a second.
     *
     * @param contentStore the store
     * @param topic        the topic
     * @return the snapshot text
     * @throws InterruptedException when the reading thread is interrupted
     */
    public static String read(ContentStore contentStore, String topic) throws InterruptedException {
        StringBuilder text = new StringBuilder();
        try (ContentStreamConsumer consumer = contentStore.contentStream().consumer(topic)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                append(text, buffer);
            }
        }
        return text.toString();
    }

    private static void append(StringBuilder text, ContentStreamBuffer buffer) {
        text.append("position ").append(buffer.position()).append('\n');
        for (String key : new TreeSet<>(buffer.keys())) {
            byte[] content = buffer.get(key);
            Optional<List<String>> manifest = MANIFEST_KEY.equals(key) ? manifestEntries(content) : Optional.empty();
            Optional<String> mark = MARK_KEY.equals(key) ? mark(content) : Optional.empty();
            if (manifest.isPresent()) {
                // the rawdata store keeps the manifest as content: its entries, masked, not its bytes
                manifest.get().forEach(entry -> text.append("  manifest ").append(entry).append('\n'));
            } else if (mark.isPresent()) {
                // the mark of a record of a page topic: its JSON, with where the stream was when the run started masked
                text.append("  content ").append(key).append(' ').append(mark.get()).append('\n');
            } else {
                text.append("  content ").append(key).append(" sha256:").append(sha256(content))
                        .append(' ').append(content.length).append(" bytes\n");
            }
        }
        for (MetadataContent entry : buffer.manifest()) {
            text.append("  manifest ").append(masked(element(entry))).append('\n');
        }
    }

    /**
     * Compares a snapshot with a golden file. With the system property {@value #UPDATE_PROPERTY} set to {@code true},
     * or when the file does not exist, it writes the file instead; a missing file then fails the test, so a new golden
     * file is always looked at before it is committed.
     *
     * @param actual     the snapshot
     * @param goldenFile the golden file, as a path in the module's sources
     */
    public static void assertGolden(String actual, Path goldenFile) {
        try {
            boolean exists = Files.exists(goldenFile);
            if (Boolean.getBoolean(UPDATE_PROPERTY) || !exists) {
                Files.createDirectories(goldenFile.toAbsolutePath().getParent());
                Files.writeString(goldenFile, actual, StandardCharsets.UTF_8);
                if (!exists) {
                    fail("Wrote the new golden file " + goldenFile + "; check it and run again");
                }
                return;
            }
            assertEquals(Files.readString(goldenFile, StandardCharsets.UTF_8), actual, "the stream differs from " + goldenFile);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the metadata of a content as a JSON object
    static ObjectNode element(MetadataContent metadata) {
        try {
            return (ObjectNode) MAPPER.readTree(metadata.toJSON());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String masked(ObjectNode element) {
        ObjectNode copy = element.deepCopy();
        if (copy.get("metadata") instanceof ObjectNode metadataNode) {
            MASKED_METADATA.stream().filter(metadataNode::has).forEach(name -> metadataNode.put(name, "*"));
            if (MARK_KEY.equals(metadataNode.path("content-key").asText()) && metadataNode.has(CONTENT_LENGTH)) {
                metadataNode.put(CONTENT_LENGTH, "*");
            }
        }
        if (copy.get("http-info") instanceof ObjectNode httpInfoNode) {
            for (String headers : List.of("request-headers", "response-headers")) {
                if (httpInfoNode.get(headers) instanceof ObjectNode headerNode) {
                    maskHeaders(headerNode);
                }
            }
        }
        try {
            return MAPPER.writeValueAsString(MAPPER.treeToValue(copy, Object.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void maskHeaders(ObjectNode headerNode) {
        List<String> names = new ArrayList<>();
        headerNode.fieldNames().forEachRemaining(names::add);
        names.stream().filter(name -> MASKED_HEADERS.contains(name.toLowerCase(Locale.ROOT)))
                .forEach(name -> headerNode.put(name, "*"));
        // dc's own User-Agent names its version, which every release changes
        names.stream().filter(USER_AGENT::equalsIgnoreCase)
                .filter(name -> headerNode.get(name).asText().startsWith(DC_AGENT))
                .forEach(name -> headerNode.put(name, DC_AGENT + "*"));
    }

    // the masked entries of a manifest.json, or none when the content is not a JSON array of objects (encrypted)
    static Optional<List<String>> manifestEntries(byte[] content) {
        JsonNode array;
        try {
            array = MAPPER.readTree(content);
        } catch (IOException _) {
            return Optional.empty();
        }
        if (array == null || !array.isArray()) {
            return Optional.empty();
        }
        List<String> entries = new ArrayList<>();
        for (JsonNode element : array) {
            if (!(element instanceof ObjectNode objectNode)) {
                return Optional.empty();
            }
            entries.add(masked(objectNode));
        }
        return Optional.of(entries);
    }

    // the mark of a record of a page topic as its JSON, where the stream was masked; none when the content is not a
    // JSON object (encrypted)
    static Optional<String> mark(byte[] content) {
        JsonNode mark;
        try {
            mark = MAPPER.readTree(content);
        } catch (IOException _) {
            return Optional.empty();
        }
        if (!(mark instanceof ObjectNode object)) {
            return Optional.empty();
        }
        maskPlace(object.get("streamAt"));
        if (object.get("state") instanceof ObjectNode state) {
            state.forEach(summary -> {
                maskPlace(summary.get("streamAt"));
                maskPlace(summary.get("since"));
                maskPlace(summary.get("passAt"));
                maskPlace(summary.get("overlap"));
            });
        }
        return Optional.of(object.toString());
    }

    // where the stream was: the id a run counts it from and its count since, both run by run
    private static void maskPlace(JsonNode place) {
        if (place instanceof ObjectNode streamAt) {
            streamAt.put("after", "*");
            streamAt.put("count", "*");
        }
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
