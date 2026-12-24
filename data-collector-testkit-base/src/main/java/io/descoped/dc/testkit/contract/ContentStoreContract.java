package io.descoped.dc.testkit.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.api.content.StoredMessage;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.ids.TimeOrderedIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every content store does, as tests: a provider's test class extends it, says how its store is made, and
 * passes. A caller of {@link ContentStore} can then not tell the stores apart, except in what a store says of itself
 * with the hooks: whether it {@link #keepsContent() keeps the content}, whether its last positions
 * {@link #keepsPositionsAfterClose() outlive the store}, and whether it {@link #encrypts() encrypts}. Locking a
 * topic is not part of the contract.
 * <p>
 * Every test makes its own store with {@link #store(Map)} and closes it.
 */
public abstract class ContentStoreContract {

    private static final String TOPIC = "contract";
    private static final String PAGES = TOPIC + "-pages";
    private static final String ENTRY = "entry";
    private static final String DOCUMENT = "document";
    private static final String MANIFEST = "manifest.json";
    private static final String LONG_POSITION = "12345678901";

    /**
     * Creates the contract's tests.
     */
    protected ContentStoreContract() {
        // the subclass says how the store is made
    }

    /**
     * Makes a store, through its provider.
     *
     * @param limits the limits to configure, as {@link #limitsConfiguration} gave them; empty for the defaults
     * @return a new store; a second call in one test gives a store on what the first one wrote, where the store keeps
     * anything
     */
    protected abstract ContentStore store(Map<String, String> limits);

    /**
     * The configuration that gives a store limits: the keys its backend reads them by.
     *
     * @param maxPositionBytes the longest position, in UTF-8 bytes
     * @param maxPublishBytes  the most one write carries, counted as the store counts a position
     * @return the configuration, to pass to {@link #store(Map)}
     */
    protected abstract Map<String, String> limitsConfiguration(int maxPositionBytes, int maxPublishBytes);

    /**
     * The limits of a store made with no limits configured.
     *
     * @return the limits its backend gives
     */
    protected abstract ContentStoreLimits defaultLimits();

    /**
     * Names the store refuses as topics, among them a name that would reach a path as one ({@code ../up}) and one
     * that is empty.
     *
     * @return the names
     */
    protected abstract List<String> notTopics();

    /**
     * The longest name the store takes as a topic, whose page topic ({@code <topic>-pages}) it does not take, or
     * {@code null} if its backend has no such name.
     *
     * @return the name, or {@code null}
     */
    protected abstract String longestTopic();

    /**
     * Whether what is published can be read again. A store that drops the content has no last message and its
     * consumers receive nothing.
     *
     * @return {@code true} if the store keeps the content
     */
    protected abstract boolean keepsContent();

    /**
     * Whether a second store made in the same test sees the last positions the first one wrote.
     *
     * @return {@code true} if the last positions outlive the store
     */
    protected abstract boolean keepsPositionsAfterClose();

    private ContentStore store() {
        return store(Map.of());
    }

    private ContentStore store(int maxPositionBytes, int maxPublishBytes) {
        return store(limitsConfiguration(maxPositionBytes, maxPublishBytes));
    }

    private static FetchInfo request() {
        return FetchInfo.http(List.of(), "http://localhost/contract", 200, Map.of(), Map.of(), 1);
    }

    private static byte[] bytes(String content) {
        return content.getBytes(StandardCharsets.UTF_8);
    }

    private static void document(ContentStore store, String position) {
        store.bufferDocument(TOPIC, position, DOCUMENT, bytes("content of " + position), request());
    }

    private static List<String> keys(ContentStore store, String position) {
        return List.copyOf(store.contentKeys(TOPIC, position));
    }

    private static void refused(Class<? extends RuntimeException> with, String what, Executable call) {
        assertThrows(with, call, what);
    }

    /**
     * The last position of a topic is the last one published to it, as soon as the publish returns, and the stream
     * says the same.
     */
    @Test
    public void thatTheLastPositionIsTheLastOnePublished() {
        try (ContentStore store = store()) {
            assertNull(store.lastPosition(TOPIC), "nothing is published yet");
            assertNull(store.contentStream().lastPosition(TOPIC));

            document(store, "1");
            document(store, "2");
            document(store, "3");
            assertNull(store.lastPosition(TOPIC), "buffering publishes nothing");

            store.publish(TOPIC, "1", "2");
            assertEquals("2", store.lastPosition(TOPIC));
            assertEquals("2", store.contentStream().lastPosition(TOPIC));

            store.publish(TOPIC, "3");
            assertEquals("3", store.lastPosition(TOPIC));
            assertEquals("3", store.contentStream().lastPosition(TOPIC));
            assertNull(store.lastPosition("another-topic"));
        }
    }

    /**
     * A page document is written at once, to the page topic, and moves that topic's last position only.
     */
    @Test
    public void thatAPageDocumentMovesTheLastPositionOfThePageTopic() {
        try (ContentStore store = store()) {
            store.addPaginationDocument(TOPIC, "1", null, null, "page", bytes("a page"), request());
            store.addPaginationDocument(TOPIC, "11", null, null, "page", bytes("the next page"), request());

            assertEquals("11", store.lastPosition(PAGES));
            assertEquals("11", store.contentStream().lastPosition(PAGES));
            assertNull(store.lastPosition(TOPIC));
            assertEquals(List.of(), keys(store, "1"), "a page document is not buffered");
        }
    }

    /**
     * A record and a page are written at once in one message of the page topic, each under its key, the record of
     * resource type {@code record} and the page of resource type {@code page}; a record may be written alone. Each is
     * read back as the store was given it. A key without its content is refused, and so are a record and a page under
     * one key, and nothing is written.
     *
     * @throws InterruptedException if the page topic cannot be read
     */
    @Test
    public void thatARecordAndAPageAreOneMessageOfThePageTopic() throws InterruptedException {
        try (ContentStore store = store()) {
            refused(NullPointerException.class, "a record key without its record",
                    () -> store.addPaginationDocument(TOPIC, "1", "mark", null, "page", bytes("x"), request()));
            refused(NullPointerException.class, "a record without its key",
                    () -> store.addPaginationDocument(TOPIC, "1", null, bytes("x"), null, null, null));
            refused(NullPointerException.class, "a message with neither",
                    () -> store.addPaginationDocument(TOPIC, "1", null, null, null, null, null));
            refused(IllegalArgumentException.class, "a record and a page under one key",
                    () -> store.addPaginationDocument(TOPIC, "1", "page", bytes("x"), "page", bytes("y"), request()));
            assertNull(store.lastPosition(PAGES), "nothing refused is written");

            store.addPaginationDocument(TOPIC, "1", "mark", bytes("the mark"), "page", bytes("a page"), request());
            store.addPaginationDocument(TOPIC, "2", "mark", bytes("the end"), null, null, null);
            assertEquals("2", store.lastPosition(PAGES));
            if (!keepsContent()) {
                return;
            }
            List<String> read = new ArrayList<>();
            store.read(PAGES, "2", (position, contents) -> {
                List<String> lines = new ArrayList<>();
                for (JsonNode entry : manifest(contents.apply(MetadataContent.CONTENT_KEY))) {
                    lines.add(line(entry));
                }
                read.add(position + " " + text(contents.apply("mark")) + " " + text(contents.apply("page")) + " "
                        + lines);
            });
            assertEquals(List.of("1 the mark a page [mark record 8, page page 6]", "2 the end null [mark record 7]"),
                    read);
        }
    }

    private static JsonNode manifest(byte[] content) {
        try {
            return new ObjectMapper().readTree(content);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("The manifest is not JSON", e);
        }
    }

    private static String text(byte[] content) {
        return content == null ? null : new String(content, StandardCharsets.UTF_8);
    }

    /**
     * The content keys of a position are in the order buffered, a content key buffered again is not listed twice,
     * and a published position has none.
     */
    @Test
    public void thatContentKeysAreInTheOrderBufferedUntilThePositionIsPublished() {
        try (ContentStore store = store()) {
            assertEquals(List.of(), keys(store, "1"));

            store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, bytes("an entry"), request(), Map.of());
            store.bufferDocument(TOPIC, "1", "b", bytes("b"), request());
            store.bufferDocument(TOPIC, "1", "a", bytes("a"), request());
            store.bufferDocument(TOPIC, "1", "b", bytes("b again"), request());

            assertEquals(List.of(ENTRY, "b", "a"), keys(store, "1"));
            assertEquals(List.of(), keys(store, "2"), "another position");
            assertEquals(List.of(), List.copyOf(store.contentKeys("another-topic", "1")), "another topic");

            store.publish(TOPIC, "1");
            assertEquals(List.of(), keys(store, "1"));
        }
    }

    /**
     * Discarded content is never published: one position, or every position of a topic.
     */
    @Test
    public void thatDiscardDropsWhatIsBuffered() {
        try (ContentStore store = store()) {
            document(store, "1");
            document(store, "2");
            document(store, "3");
            store.bufferDocument("another-topic", "1", DOCUMENT, bytes("kept"), request());

            store.discard(TOPIC, "2");
            assertEquals(List.of(), keys(store, "2"));
            assertEquals(List.of(DOCUMENT), keys(store, "1"));
            refused(IllegalArgumentException.class, "a discarded position has nothing to publish", () -> store.publish(TOPIC, "2"));

            store.discard(TOPIC);
            assertEquals(List.of(), keys(store, "1"));
            assertEquals(List.of(), keys(store, "3"));
            assertEquals(List.of(DOCUMENT), List.copyOf(store.contentKeys("another-topic", "1")));
            store.discard(TOPIC, "never-buffered");
            store.discard("never-used");

            assertNull(store.lastPosition(TOPIC));
            assertEquals(1, store.monitor().build().activePositionCount);
        }
    }

    /**
     * A name that is not a topic name is refused wherever the store reads or writes the topic, and nothing is left
     * behind; a missing name too.
     */
    @Test
    public void thatATopicNameIsCheckedWhereverATopicIsReadOrWritten() {
        try (ContentStore store = store()) {
            ContentStream stream = store.contentStream();
            for (String name : notTopics()) {
                String shown = "'" + (name.length() > 20 ? name.substring(0, 20) + "..." : name) + "'";
                refused(IllegalArgumentException.class, "lastPosition " + shown, () -> store.lastPosition(name));
                refused(IllegalArgumentException.class, "bufferDocument " + shown, () -> store.bufferDocument(name, "1", DOCUMENT, bytes("x"), request()));
                refused(IllegalArgumentException.class, "bufferPaginationEntryDocument " + shown,
                        () -> store.bufferPaginationEntryDocument(name, "1", ENTRY, bytes("x"), request(), Map.of()));
                refused(IllegalArgumentException.class, "addPaginationDocument " + shown, () -> store.addPaginationDocument(name, "1", null, null, "page", bytes("x"), request()));
                refused(IllegalArgumentException.class, "publish " + shown, () -> store.publish(name, "1"));
                refused(IllegalArgumentException.class, "the stream's lastPosition " + shown, () -> stream.lastPosition(name));
                refused(IllegalArgumentException.class, "the stream's lastMessage " + shown, () -> stream.lastMessage(name));
                refused(IllegalArgumentException.class, "the stream's producer " + shown, () -> stream.producer(name));
                refused(IllegalArgumentException.class, "the stream's consumer " + shown, () -> stream.consumer(name));
                assertEquals(List.of(), List.copyOf(store.contentKeys(name, "1")));
            }
            refused(NullPointerException.class, "lastPosition without a topic", () -> store.lastPosition(null));
            refused(NullPointerException.class, "bufferDocument without a topic", () -> store.bufferDocument(null, "1", DOCUMENT, bytes("x"), request()));
            refused(NullPointerException.class, "publish without a topic", () -> store.publish(null, "1"));

            // the longest name is a topic, and its page topic, six characters longer, is not
            String longest = longestTopic();
            if (longest != null) {
                store.bufferDocument(longest, "1", DOCUMENT, bytes("x"), request());
                store.publish(longest, "1");
                assertEquals("1", store.lastPosition(longest));
                refused(IllegalArgumentException.class, "a page of the longest topic", () -> store.addPaginationDocument(longest, "1", null, null, "page", bytes("x"), request()));
            }

            assertEquals(0, store.monitor().build().activePositionCount, "nothing is left of what was refused");
        }
    }

    /**
     * A document without a position, a content key or content is refused, and an entry without a request, and
     * nothing is buffered. A document without a request is a record dc writes itself ({@link #thatARecordHasNoRequest}).
     */
    @Test
    public void thatADocumentWithAPartMissingIsRefusedAndNothingIsBuffered() {
        try (ContentStore store = store()) {
            byte[] content = bytes("x");
            FetchInfo request = request();
            refused(NullPointerException.class, "a document without a position", () -> store.bufferDocument(TOPIC, null, DOCUMENT, content, request));
            refused(NullPointerException.class, "a document without a content key", () -> store.bufferDocument(TOPIC, "1", null, content, request));
            refused(NullPointerException.class, "a document without content", () -> store.bufferDocument(TOPIC, "1", DOCUMENT, null, request));
            refused(NullPointerException.class, "an entry without a position", () -> store.bufferPaginationEntryDocument(TOPIC, null, ENTRY, content, request, Map.of()));
            refused(NullPointerException.class, "an entry without a content key", () -> store.bufferPaginationEntryDocument(TOPIC, "1", null, content, request, Map.of()));
            refused(NullPointerException.class, "an entry without content", () -> store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, null, request, Map.of()));
            refused(NullPointerException.class, "an entry without a request", () -> store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, content, null, Map.of()));
            refused(NullPointerException.class, "a page without a position", () -> store.addPaginationDocument(TOPIC, null, null, null, "page", content, request));
            refused(NullPointerException.class, "a page without a content key", () -> store.addPaginationDocument(TOPIC, "1", null, null, null, content, request));
            refused(NullPointerException.class, "a page without content", () -> store.addPaginationDocument(TOPIC, "1", null, null, "page", null, request));
            refused(NullPointerException.class, "a publish of a missing position", () -> store.publish(TOPIC, (String) null));

            assertEquals(List.of(), keys(store, "1"));
            HealthContentStreamMonitor.ContentStreamInfo counts = store.monitor().build();
            assertEquals(0, counts.activePositionCount);
            assertEquals(0L, counts.documentBufferCount);
            assertEquals(0L, counts.paginationEntryBufferCount);
            assertEquals(0L, counts.paginationDocumentCount);
            assertNull(store.lastPosition(TOPIC));
            assertNull(store.lastPosition(PAGES));
        }
    }

    /**
     * {@code manifest.json} is the store's own content key: the store writes its manifest there at publish. A
     * document under that key is refused in every store, with nothing buffered, and never replaced by the manifest
     * with no error.
     */
    @Test
    public void thatTheManifestsContentKeyIsRefusedForADocument() {
        try (ContentStore store = store()) {
            byte[] content = bytes("x");
            FetchInfo request = request();
            refused(IllegalArgumentException.class, "a document under the manifest's key", () -> store.bufferDocument(TOPIC, "1", MANIFEST, content, request));
            refused(IllegalArgumentException.class, "a record under the manifest's key", () -> store.bufferDocument(TOPIC, "1", MANIFEST, content, null));
            refused(IllegalArgumentException.class, "an entry under the manifest's key", () -> store.bufferPaginationEntryDocument(TOPIC, "1", MANIFEST, content, request, Map.of()));
            refused(IllegalArgumentException.class, "a page under the manifest's key", () -> store.addPaginationDocument(TOPIC, "1", null, null, MANIFEST, content, request));
            refused(IllegalArgumentException.class, "a record of a page under the manifest's key", () -> store.addPaginationDocument(TOPIC, "1", MANIFEST, content, null, null, null));
            refused(IllegalArgumentException.class, "a document of a page under the manifest's key", () -> store.addPaginationDocument(TOPIC, "1", "record", content, MANIFEST, content, request));

            assertEquals(List.of(), keys(store, "1"));
            assertEquals(0, store.monitor().build().activePositionCount, "nothing is buffered");
            assertNull(store.lastPosition(PAGES), "and no page is written");
        }
    }

    /**
     * An entry's state holds strings, integers and booleans. Another value fails the entry in every store, and
     * nothing is buffered.
     *
     * @throws InterruptedException if what was published cannot be read
     */
    @Test
    public void thatAnEntryStateTheManifestCannotHoldFailsTheEntry() throws InterruptedException {
        try (ContentStore store = store()) {
            refused(IllegalStateException.class, "a long", () -> store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, bytes("x"), request(), Map.of("a", 1L)));
            refused(IllegalStateException.class, "a double", () -> store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, bytes("x"), request(), Map.of("a", 1.5d)));
            refused(IllegalStateException.class, "a list", () -> store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, bytes("x"), request(), Map.of("a", List.of("b"))));
            assertEquals(List.of(), keys(store, "1"));
            assertEquals(0, store.monitor().build().activePositionCount);

            Map<String, Object> state = new LinkedHashMap<>();
            state.put("text", "value");
            state.put("number", 7);
            state.put("flag", true);
            store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, bytes("x"), request(), state);
            store.bufferPaginationEntryDocument(TOPIC, "2", ENTRY, bytes("x"), request(), null);
            store.publish(TOPIC, "1", "2");
            assertEquals("2", store.lastPosition(TOPIC));

            if (keepsContent() && !encrypts()) {
                store.closeTopic(TOPIC);
                try (ContentStreamConsumer consumer = store.contentStream().consumer(TOPIC)) {
                    JsonNode first = manifest(consumer.receive(5, TimeUnit.SECONDS)).get(0);
                    assertEquals("{\"text\":\"value\",\"number\":7,\"flag\":true}", first.get("state").toString());
                    JsonNode second = manifest(consumer.receive(5, TimeUnit.SECONDS)).get(0);
                    assertFalse(second.has("state"), "no state, no state in the manifest");
                }
            }
        }
    }

    private static JsonNode manifest(ContentStreamBuffer message) {
        assertNotNull(message, "a message");
        try {
            return new ObjectMapper().readTree(message.get(MANIFEST));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("The manifest is not JSON", e);
        }
    }

    /**
     * A publish that names a position with nothing buffered, or names a position twice, is refused before anything
     * is written, and what is buffered stays buffered.
     */
    @Test
    public void thatAPublishOfAPositionWithNothingBufferedIsRefusedBeforeAnythingIsWritten() {
        try (ContentStore store = store()) {
            document(store, "1");
            document(store, "3");

            refused(IllegalArgumentException.class, "position 2 has nothing buffered", () -> store.publish(TOPIC, "1", "2", "3"));
            refused(IllegalArgumentException.class, "position 1 is named twice", () -> store.publish(TOPIC, "1", "1"));
            refused(IllegalArgumentException.class, "nothing was ever buffered", () -> store.publish("another-topic", "1"));

            assertNull(store.lastPosition(TOPIC), "nothing is written");
            assertEquals(List.of(DOCUMENT), keys(store, "1"));
            assertEquals(List.of(), keys(store, "2"), "and nothing is left behind for the position");
            assertEquals(List.of(DOCUMENT), keys(store, "3"));
            assertEquals(0L, store.monitor().build().publishedPositionCount);

            store.publish(TOPIC);
            assertNull(store.lastPosition(TOPIC), "a publish of no positions writes nothing");

            store.publish(TOPIC, "1", "3");
            assertEquals("3", store.lastPosition(TOPIC));
        }
    }

    /**
     * A store reports its limits: the defaults, or what its configuration says.
     */
    @Test
    public void thatAStoreReportsItsLimits() {
        try (ContentStore store = store()) {
            assertEquals(defaultLimits(), store.limits());
        }
        try (ContentStore store = store(10, 600)) {
            assertEquals(new ContentStoreLimits(10, 600), store.limits());
        }
    }

    /**
     * A position longer than the limit is taken when it is buffered and refused when it is published; its buffer
     * is dropped.
     */
    @Test
    public void thatAPositionLongerThanTheLimitIsRefusedAtPublish() {
        try (ContentStore store = store(10, 5000)) {
            document(store, "1234567890");
            document(store, LONG_POSITION);
            assertEquals(List.of(DOCUMENT), keys(store, LONG_POSITION), "buffering does not check the limits");

            store.publish(TOPIC, "1234567890");
            assertEquals("1234567890", store.lastPosition(TOPIC), "the longest position is taken");

            refused(IllegalArgumentException.class, "one byte too long", () -> store.publish(TOPIC, LONG_POSITION));
            assertEquals(List.of(), keys(store, LONG_POSITION));
            assertEquals("1234567890", store.lastPosition(TOPIC));

            refused(IllegalArgumentException.class, "a page at a position too long", () -> store.addPaginationDocument(TOPIC, LONG_POSITION, null, null, "page", bytes("x"), request()));
            assertNull(store.lastPosition(PAGES));
        }
    }

    /**
     * A publish goes in as many writes as the publish limit needs, in order. A refused position stops it: the
     * writes before it are stored, the rest are not, and every buffer of the publish is dropped.
     */
    @Test
    public void thatAPublishIsWrittenInOrderUntilTheWriteThatIsRefused() {
        // every position is a write of its own: two of them are more than 600 bytes
        try (ContentStore store = store(10, 600)) {
            document(store, "1");
            document(store, LONG_POSITION);
            document(store, "3");

            refused(IllegalArgumentException.class, "the second write", () -> store.publish(TOPIC, "1", LONG_POSITION, "3"));

            assertEquals("1", store.lastPosition(TOPIC), "the write before the refused one is stored");
            assertEquals(List.of(), keys(store, "1"));
            assertEquals(List.of(), keys(store, LONG_POSITION));
            assertEquals(List.of(), keys(store, "3"));
        }
    }

    /**
     * A write is stored as a whole or not at all: a refused position refuses the positions that share its write.
     */
    @Test
    public void thatNothingOfARefusedWriteIsStored() {
        // the three positions are one write
        try (ContentStore store = store(10, 5000)) {
            document(store, "1");
            document(store, LONG_POSITION);
            document(store, "3");

            refused(IllegalArgumentException.class, "the only write", () -> store.publish(TOPIC, "1", LONG_POSITION, "3"));

            assertNull(store.lastPosition(TOPIC), "nothing of a refused write is stored");
            assertEquals(List.of(), keys(store, "1"));
            assertEquals(List.of(), keys(store, "3"));
        }
    }

    /**
     * Positions that together are more than one write may carry are all published, in order; one position that no
     * write can hold is refused, and so is such a page document.
     *
     * @throws InterruptedException if what was published cannot be read
     */
    @Test
    public void thatOnlyAPositionNoWriteCanHoldIsRefusedForItsSize() throws InterruptedException {
        try (ContentStore store = store(100, 1000)) {
            List<String> positions = new ArrayList<>();
            for (int position = 1; position <= 10; position++) {
                positions.add(String.valueOf(position));
                store.bufferDocument(TOPIC, String.valueOf(position), DOCUMENT, new byte[200], request());
            }
            store.publish(TOPIC, positions.toArray(new String[0]));
            assertEquals("10", store.lastPosition(TOPIC));
            assertEquals(10L, store.monitor().build().publishedPositionCount);
            if (keepsContent()) {
                store.closeTopic(TOPIC);
                List<String> published = new ArrayList<>();
                try (ContentStreamConsumer consumer = store.contentStream().consumer(TOPIC)) {
                    ContentStreamBuffer message;
                    while ((message = consumer.receive(300, TimeUnit.MILLISECONDS)) != null) {
                        published.add(message.position());
                    }
                }
                assertEquals(positions, published);
            }

            store.bufferDocument(TOPIC, "11", DOCUMENT, new byte[1000], request());
            refused(IllegalArgumentException.class, "a position of more than a write", () -> store.publish(TOPIC, "11"));
            assertEquals("10", store.lastPosition(TOPIC));
            assertEquals(List.of(), keys(store, "11"));

            refused(IllegalArgumentException.class, "a page of more than a write", () -> store.addPaginationDocument(TOPIC, "1", null, null, "page", new byte[1000], request()));
            assertNull(store.lastPosition(PAGES));
            assertEquals(0L, store.monitor().build().paginationDocumentCount, "a refused page is not counted");
        }
    }

    /**
     * The monitor is one for the store's life, is up while the store is open, and counts what the store is given.
     */
    @Test
    public void thatTheMonitorCountsWhatTheStoreIsGiven() {
        ContentStore store = store();
        try (store) {
            HealthContentStreamMonitor monitor = store.monitor();
            assertSame(monitor, store.monitor());
            assertTrue(monitor.isUp(), "an open store is up");

            store.addPaginationDocument(TOPIC, "1", null, null, "page", new byte[30], request());
            store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, new byte[4], request(), Map.of());
            store.bufferPaginationEntryDocument(TOPIC, "2", ENTRY, new byte[4], request(), Map.of());
            store.bufferDocument(TOPIC, "1", DOCUMENT, new byte[6], request());

            HealthContentStreamMonitor.ContentStreamInfo buffered = monitor.build();
            assertNull(buffered.lastSeenTimestamp, "nothing is published yet");
            assertEquals(1L, buffered.paginationDocumentCount);
            assertEquals(2L, buffered.paginationEntryBufferCount);
            assertEquals(1L, buffered.documentBufferCount);
            assertEquals(2, buffered.activePositionCount);
            assertEquals(3, buffered.activeBufferCount);
            assertEquals(0L, buffered.publishedPositionCount);
            if (!encrypts()) {
                assertEquals(30, buffered.averagePaginationDocumentSize);
                assertEquals(4, buffered.averagePaginationEntryBufferSize);
                assertEquals(6, buffered.averageDocumentBufferSize);
            }

            store.publish(TOPIC, "1", "2");

            HealthContentStreamMonitor.ContentStreamInfo published = monitor.build();
            assertNotNull(published.lastSeenTimestamp);
            assertEquals(2L, published.publishedPositionCount);
            assertEquals(3L, published.publishedBufferCount, "the manifests are not counted");
            assertEquals(1L, published.lastPublishedBufferCount, "position 2 had one document");
            assertEquals(0, published.activePositionCount);
            assertEquals(0, published.activeBufferCount);
        }
        assertFalse(store.monitor().isUp(), "a closed store is down");
    }

    /**
     * Whether the store is configured to encrypt what it keeps. Its stored lengths, and so the sizes its monitor
     * reports and its limits count, are then more than the lengths it was given, and what a reader gets is not what
     * was buffered.
     *
     * @return {@code false}, unless the store's test says otherwise
     */
    protected boolean encrypts() {
        return false;
    }

    /**
     * After {@code close()}, reading the last position, buffering and publishing are refused; what was buffered can
     * still be listed and discarded, and closing again does nothing.
     */
    @Test
    public void thatAClosedStoreRefusesToReadAndWrite() {
        ContentStore store = store();
        document(store, "1");
        assertFalse(store.isClosed());

        store.close();

        assertTrue(store.isClosed());
        Class<ClosedContentStreamException> closed = ClosedContentStreamException.class;
        refused(closed, "lastPosition", () -> store.lastPosition(TOPIC));
        refused(closed, "bufferDocument", () -> store.bufferDocument(TOPIC, "2", DOCUMENT, bytes("x"), request()));
        refused(closed, "bufferPaginationEntryDocument", () -> store.bufferPaginationEntryDocument(TOPIC, "2", ENTRY, bytes("x"), request(), Map.of()));
        refused(closed, "addPaginationDocument", () -> store.addPaginationDocument(TOPIC, "2", null, null, "page", bytes("x"), request()));
        refused(closed, "publish", () -> store.publish(TOPIC, "1"));
        refused(closed, "last", () -> store.last(TOPIC, message -> fail("no message")));
        UUID id = TimeOrderedIds.generate();
        refused(closed, "read", () -> store.read(TOPIC, null, id, message -> fail("no message")));
        refused(closed, "read of a part", () -> store.read(TOPIC, null, 1, message -> fail("no message")));
        ContentStream stream = store.contentStream();
        refused(closed, "the stream's lastPosition", () -> stream.lastPosition(TOPIC));
        refused(closed, "the stream's lastMessage", () -> stream.lastMessage(TOPIC));
        refused(closed, "the stream's producer", () -> stream.producer(TOPIC));
        refused(closed, "the stream's consumer", () -> stream.consumer(TOPIC));

        assertEquals(List.of(DOCUMENT), keys(store, "1"));
        store.discard(TOPIC, "1");
        store.discard(TOPIC);
        assertEquals(List.of(), keys(store, "1"));
        store.closeTopic(TOPIC);
        store.close();
        assertTrue(store.isClosed());
    }

    /**
     * A topic that was closed is written again when it is published to; closing a topic that was never written does
     * nothing.
     */
    @Test
    public void thatAClosedTopicIsWrittenAgain() {
        try (ContentStore store = store()) {
            document(store, "1");
            store.publish(TOPIC, "1");

            store.closeTopic(TOPIC);
            store.closeTopic("never-written");
            assertEquals("1", store.lastPosition(TOPIC));

            document(store, "2");
            store.publish(TOPIC, "2");
            assertEquals("2", store.lastPosition(TOPIC));
        }
    }

    /**
     * The stream is one for the store's life. Its builders chain and keep the position and the keys, its producer
     * publishes what it was given, and a consumer knows its topic and whether it is closed.
     */
    @Test
    public void thatTheStreamsProducerAndConsumerWorkTheSame() {
        try (ContentStore store = store()) {
            ContentStream stream = store.contentStream();
            assertSame(stream, store.contentStream());

            ContentStreamProducer producer = stream.producer(TOPIC);
            assertSame(producer, stream.producer(TOPIC), "one producer of a topic");
            ContentStreamBuffer.Builder builder = producer.builder();
            assertSame(builder, builder.position("1"));
            assertSame(builder, builder.put("b", bytes("b")));
            assertSame(builder, builder.buffer("a", bytes("a"), null));
            assertEquals("1", builder.position());
            assertEquals(List.of("b", "a"), List.copyOf(builder.keys()));

            producer.publishBuilders(builder, producer.builder().position("2").put("b", bytes("b")));
            assertEquals("2", stream.lastPosition(TOPIC));
            producer.publish("never-produced");
            assertEquals("2", stream.lastPosition(TOPIC), "the producer skips a position it was not given");

            ContentStreamConsumer consumer = stream.consumer(TOPIC);
            assertEquals(TOPIC, consumer.topic());
            assertFalse(consumer.isClosed());
            consumer.close();
            assertTrue(consumer.isClosed());
            refused(ClosedContentStreamException.class, "receive on a closed consumer", () -> consumer.receive(1, TimeUnit.MILLISECONDS));
        }
    }

    /**
     * What is published can be read again from a store that keeps the content, once its topic is closed (a store
     * may show it earlier): the documents,
     * the last content of a content key buffered twice, and a manifest with an entry for every document buffered,
     * whose {@code content-length} is the length the store was given. A store that drops the content has no last
     * message, and its consumer receives nothing.
     *
     * @throws InterruptedException if what was published cannot be read
     */
    @Test
    public void thatWhatIsPublishedIsReadAgainWhereTheStoreKeepsIt() throws InterruptedException {
        try (ContentStore store = store()) {
            store.bufferPaginationEntryDocument(TOPIC, "1", ENTRY, bytes("an entry"), request(), Map.of());
            store.bufferDocument(TOPIC, "1", DOCUMENT, bytes("first"), request());
            store.bufferDocument(TOPIC, "1", DOCUMENT, bytes("the last"), request());
            store.publish(TOPIC, "1");
            store.closeTopic(TOPIC);

            ContentStreamBuffer last = store.contentStream().lastMessage(TOPIC);
            try (ContentStreamConsumer consumer = store.contentStream().consumer(TOPIC)) {
                ContentStreamBuffer received = consumer.receive(keepsContent() ? 5000 : 1, TimeUnit.MILLISECONDS);
                if (!keepsContent()) {
                    assertNull(last, "no last message");
                    assertNull(received, "and nothing to receive");
                    return;
                }
                assertNotNull(received);
                assertNotNull(last);
                assertEquals("1", last.position());
                assertEquals(last.id(), received.id());
                assertNotNull(last.id(), "a stored position has an id");
                assertEquals(Set.of(ENTRY, DOCUMENT, MANIFEST), Set.copyOf(last.keys()), "the documents and the manifest, in the order the provider reads them");
                if (!encrypts()) {
                    assertArrayEquals(bytes("an entry"), last.get(ENTRY));
                    assertArrayEquals(bytes("the last"), last.get(DOCUMENT));
                    JsonNode manifest = manifest(last);
                    assertEquals(3, manifest.size());
                    assertEquals(List.of(ENTRY + " entry 8", DOCUMENT + " document 5", DOCUMENT + " document 8"), List.of(
                            line(manifest.get(0)), line(manifest.get(1)), line(manifest.get(2))));
                    // a document is a source's answer as it came, with its size and SHA-256; an entry is an item
                    assertNull(manifest.get(0).get("metadata").get("sha-256"), "an entry");
                    assertEquals(8, manifest.get(2).get("metadata").get("size").asInt());
                    assertEquals("82a605fd692064ce853c222f838bf8b7e5843dea6e50878a12bfcc2858228c21",
                            manifest.get(2).get("metadata").get("sha-256").asText());
                }
            }
        }
    }

    /**
     * Each consumer of a topic is its caller's own: two consumers both receive the topic from its first message, what
     * one receives the other still receives, a read of the topic reads every message while another reader is part of
     * the way through it, and closing a consumer, or that read, leaves the other consumer open. So a reader of a
     * topic, such as a dump of it to files, never takes a message from a run that reads the topic back. A store that
     * keeps no content gives each consumer of its own too, which receives nothing.
     *
     * @throws InterruptedException if the topic cannot be read
     */
    @Test
    public void thatEachConsumerOfATopicIsItsCallersOwn() throws InterruptedException {
        try (ContentStore store = store()) {
            for (String position : List.of("1", "2", "3")) {
                store.bufferDocument(TOPIC, position, DOCUMENT, bytes(position), request());
            }
            store.publish(TOPIC, "1", "2", "3");
            store.closeTopic(TOPIC);
            ContentStream stream = store.contentStream();
            try (ContentStreamConsumer dump = stream.consumer(TOPIC)) {
                ContentStreamConsumer other = stream.consumer(TOPIC);
                assertNotSame(dump, other, "a consumer of its own");
                if (keepsContent()) {
                    assertEquals("1", dump.receive(5, TimeUnit.SECONDS).position());
                    assertEquals("1", other.receive(5, TimeUnit.SECONDS).position(), "from the topic's start");
                    assertEquals("2", other.receive(5, TimeUnit.SECONDS).position());
                }
                other.close();
                assertTrue(other.isClosed());
                assertFalse(dump.isClosed(), "closing a consumer leaves the others open");
                if (keepsContent()) {
                    List<String> read = new ArrayList<>();
                    store.read(TOPIC, null, stream.lastMessage(TOPIC).id(), message -> read.add(message.position()));
                    assertEquals(List.of("1", "2", "3"), read, "a read takes nothing another reader has taken");
                    assertFalse(dump.isClosed(), "a read leaves the others open");
                    assertEquals("2", dump.receive(5, TimeUnit.SECONDS).position(), "nor takes from them");
                    assertEquals("3", dump.receive(5, TimeUnit.SECONDS).position());
                }
            }
        }
    }

    /**
     * A document or a page document without a request is a record dc writes itself: buffered and published as any
     * other, its manifest entry has the resource type {@code record}, its topic, position, content key and length, and
     * no URL, kind, size, SHA-256 or HTTP info.
     *
     * @throws InterruptedException if what was published cannot be read
     */
    @Test
    public void thatARecordHasNoRequest() throws InterruptedException {
        try (ContentStore store = store()) {
            store.bufferDocument(TOPIC, "1", "record", bytes("{\"a\":1}"), null);
            store.bufferDocument(TOPIC, "1", DOCUMENT, bytes("a document"), request());
            assertEquals(List.of("record", DOCUMENT), keys(store, "1"));
            store.publish(TOPIC, "1");
            store.addPaginationDocument(TOPIC, "p1", null, null, "commit", bytes("{\"commit\":1}"), null);
            assertEquals("1", store.lastPosition(TOPIC));
            assertEquals("p1", store.lastPosition(PAGES));
            store.closeTopic(TOPIC);
            store.closeTopic(PAGES);
            if (!keepsContent() || encrypts()) {
                return;
            }
            try (ContentStreamConsumer consumer = store.contentStream().consumer(TOPIC)) {
                JsonNode manifest = manifest(consumer.receive(5, TimeUnit.SECONDS));
                assertEquals(2, manifest.size());
                JsonNode written = manifest.get(0);
                assertEquals("record 7", written.get("metadata").get("resource-type").asText() + " "
                        + written.get("metadata").get("content-length").asInt());
                for (String absent : List.of("url", "kind", "size", "sha-256", "content-type")) {
                    assertNull(written.get("metadata").get(absent), "a record has no " + absent);
                }
                assertNull(written.get("http-info"), "a record has no HTTP info");
                assertNull(written.get("fetch-info"), "a record has no fetch info");
                assertEquals("document", manifest.get(1).get("metadata").get("resource-type").asText());
            }
            try (ContentStreamConsumer consumer = store.contentStream().consumer(PAGES)) {
                JsonNode written = manifest(consumer.receive(5, TimeUnit.SECONDS)).get(0);
                assertEquals("record", written.get("metadata").get("resource-type").asText());
                assertNull(written.get("http-info"));
            }
        }
    }

    /**
     * A topic is read from its first message to a position while it is written, its producer open: each message's
     * position and its content under a key, as the store was given it (decrypted where the store encrypts), and none
     * after the position. The read closes the producer, and the next write opens it again. A store that keeps no
     * content cannot be read to the position.
     *
     * @throws InterruptedException if the topic cannot be read
     */
    @Test
    public void thatATopicIsReadToAPositionWhileItIsWritten() throws InterruptedException {
        try (ContentStore store = store()) {
            store.contentStream().producer(PAGES);
            store.addPaginationDocument(TOPIC, "1", null, null, "commit", bytes("one"), null);
            store.addPaginationDocument(TOPIC, "2", null, null, "commit", bytes("two"), null);
            store.addPaginationDocument(TOPIC, "3", null, null, "other", bytes("three"), null);
            store.addPaginationDocument(TOPIC, "4", null, null, "commit", bytes("four"), null);
            List<String> read = new ArrayList<>();
            if (!keepsContent()) {
                refused(IllegalStateException.class, "a topic of a store that stores no content",
                        () -> store.read(PAGES, "3", (position, contents) -> read.add(position)));
                return;
            }
            store.read(PAGES, "3", (position, contents) -> {
                byte[] content = contents.apply("commit");
                read.add(position + " " + (content == null ? null : new String(content, StandardCharsets.UTF_8))
                        + " " + new String(contents.apply(MetadataContent.CONTENT_KEY), StandardCharsets.UTF_8)
                        .contains("\"position\":\"" + position + "\""));
            });
            assertEquals(List.of("1 one true", "2 two true", "3 null true"), read, "to the position, each content and"
                    + " the manifest decrypted, a key it lacks null");

            store.addPaginationDocument(TOPIC, "5", null, null, "commit", bytes("five"), null);
            assertEquals("5", store.lastPosition(PAGES), "the next write opens the producer again");
            read.clear();
            store.read(PAGES, "5", (position, contents) -> read.add(position));
            assertEquals(List.of("1", "2", "3", "4", "5"), read);
            refused(NullPointerException.class, "a read without a position",
                    () -> store.read(PAGES, null, (position, contents) -> read.add(position)));
        }
    }

    /**
     * The last message of a topic is read while the topic is written, its producer open: its id, its position and its
     * content under a key, as the store was given it (decrypted where the store encrypts), the manifest among them. The
     * read closes the producer, and the next write opens it again; a page topic is read the same way. A topic with no
     * message gives none, and so does every topic of a store that keeps no content.
     *
     * @throws InterruptedException if the topic cannot be read
     */
    @Test
    public void thatTheLastMessageIsReadWhileTheTopicIsWritten() throws InterruptedException {
        try (ContentStore store = store()) {
            List<String> read = new ArrayList<>();
            assertFalse(store.last(TOPIC, message -> read.add(message.position())), "a topic with no message");
            store.bufferDocument(TOPIC, "1", DOCUMENT, bytes("one"), request());
            store.bufferDocument(TOPIC, "2", DOCUMENT, bytes("two"), request());
            store.publish(TOPIC, "1", "2");
            store.addPaginationDocument(TOPIC, "p1", null, null, "commit", bytes("a record"), null);
            if (!keepsContent()) {
                assertFalse(store.last(TOPIC, message -> read.add(message.position())), "no last message");
                assertFalse(store.last(PAGES, message -> read.add(message.position())), "no last record");
                assertEquals(List.of(), read);
                return;
            }
            List<UUID> ids = new ArrayList<>();
            assertTrue(store.last(TOPIC, message -> {
                ids.add(message.id());
                read.add(described(message, DOCUMENT));
            }));
            assertEquals(List.of("2 two true"), read, "the last message, its content and its manifest decrypted");
            assertNotNull(ids.getFirst(), "a stored message has an id");

            store.bufferDocument(TOPIC, "3", DOCUMENT, bytes("three"), request());
            store.publish(TOPIC, "3");
            assertEquals("3", store.lastPosition(TOPIC), "the next write opens the producer again");
            assertTrue(store.last(TOPIC, message -> {
                ids.add(message.id());
                read.add(described(message, DOCUMENT));
            }));
            assertEquals(List.of("2 two true", "3 three true"), read);
            assertTrue(TimeOrderedIds.ORDER.compare(ids.get(0), ids.get(1)) < 0, "a later message has a later id");

            read.clear();
            assertTrue(store.last(PAGES, message -> read.add(described(message, "commit") + " "
                    + (message.content("absent") == null))));
            assertEquals(List.of("p1 a record true true"), read, "the page topic's last record, a key it lacks null");
            refused(NullPointerException.class, "a read of the last message without a consumer",
                    () -> store.last(TOPIC, null));
        }
    }

    /**
     * A topic is read between two messages, by their ids, while it is written: the messages after the first, to the
     * second and with it, each content as the store was given it (decrypted where the store encrypts). A message is
     * found by its id when its position is in the topic twice, a read from no message starts at the topic's first, and
     * a read to the message it starts after is empty. A read that ends before it starts is refused, and so is one
     * without its last message. A store that keeps no content cannot be read.
     *
     * @throws InterruptedException if the topic cannot be read
     */
    @Test
    public void thatATopicIsReadBetweenTwoMessagesByTheirIds() throws InterruptedException {
        try (ContentStore store = store()) {
            List<UUID> ids = new ArrayList<>();
            for (String position : List.of("1", "2", "1", "3")) {
                store.bufferDocument(TOPIC, position, DOCUMENT, bytes("at " + ids.size()), request());
                store.publish(TOPIC, position);
                if (keepsContent()) {
                    assertTrue(store.last(TOPIC, message -> ids.add(message.id())));
                }
            }
            List<String> read = new ArrayList<>();
            if (!keepsContent()) {
                UUID from = TimeOrderedIds.generate();
                UUID to = TimeOrderedIds.generate();
                refused(IllegalStateException.class, "a topic of a store that stores no content",
                        () -> store.read(TOPIC, from, to, message -> read.add(message.position())));
                assertEquals(List.of(), read);
                return;
            }
            store.read(TOPIC, ids.get(0), ids.get(2), message -> read.add(described(message, DOCUMENT)));
            assertEquals(List.of("2 at 1 true", "1 at 2 true"), read, "after the first message, to the third and with"
                    + " it: the position 1 again, by its id");

            read.clear();
            store.read(TOPIC, null, ids.get(1), message -> read.add(message.position()));
            assertEquals(List.of("1", "2"), read, "from the topic's first message");

            store.bufferDocument(TOPIC, "4", DOCUMENT, bytes("at 4"), request());
            store.publish(TOPIC, "4");
            assertTrue(store.last(TOPIC, message -> ids.add(message.id())), "the next write opens the producer again");
            read.clear();
            store.read(TOPIC, ids.get(2), ids.get(4), message -> read.add(message.id().equals(ids.get(read.size() + 3))
                    + " " + message.position()));
            assertEquals(List.of("true 3", "true 4"), read);

            read.clear();
            store.read(TOPIC, ids.get(1), ids.get(1), message -> read.add(message.position()));
            assertEquals(List.of(), read, "a read to the message it starts after");
            refused(IllegalArgumentException.class, "a read that ends before it starts",
                    () -> store.read(TOPIC, ids.get(2), ids.get(1), message -> read.add(message.position())));
            refused(NullPointerException.class, "a read without its last message",
                    () -> store.read(TOPIC, ids.get(0), null, message -> read.add(message.position())));
            assertEquals(List.of(), read);
        }
    }

    // a message read back: its position, its content under a key, and whether its manifest names its position
    private static String described(StoredMessage message, String contentKey) {
        byte[] content = message.content(contentKey);
        return message.position() + " " + (content == null ? null : new String(content, StandardCharsets.UTF_8))
                + " " + new String(message.content(MetadataContent.CONTENT_KEY), StandardCharsets.UTF_8)
                .contains("\"position\":\"" + message.position() + "\"");
    }

    private static String line(JsonNode manifestEntry) {
        JsonNode metadata = manifestEntry.get("metadata");
        return metadata.get("content-key").asText() + " " + metadata.get("resource-type").asText() + " " + metadata.get("content-length").asInt();
    }

    /**
     * The last positions outlive the store only where the store keeps them: a second store made in the same test
     * sees them, or sees nothing. Where it does, and keeps the content, it also reads what the first one wrote
     * through the calls a resumed run makes: the last message of a topic and of its page topic, and the page topic
     * read to a position.
     *
     * @throws InterruptedException if a topic cannot be read
     */
    @Test
    public void thatTheLastPositionsOutliveTheStoreOnlyWhereItKeepsThem() throws InterruptedException {
        try (ContentStore store = store()) {
            document(store, "1");
            store.publish(TOPIC, "1");
            store.addPaginationDocument(TOPIC, "1", null, null, "page", bytes("a page"), request());
        }
        try (ContentStore again = store()) {
            assertEquals(keepsPositionsAfterClose() ? "1" : null, again.lastPosition(TOPIC));
            assertEquals(keepsPositionsAfterClose() ? "1" : null, again.lastPosition(PAGES));
            if (!keepsPositionsAfterClose() || !keepsContent()) {
                return;
            }
            // a resume reads the last message and the page topic, which a store may keep apart from the positions
            List<String> read = new ArrayList<>();
            assertTrue(again.last(TOPIC, message -> read.add(described(message, DOCUMENT))),
                    "the last message of a topic an earlier store wrote");
            assertTrue(again.last(PAGES, message -> read.add(described(message, "page"))),
                    "the last record of a page topic an earlier store wrote");
            assertEquals(List.of("1 content of 1 true", "1 a page true"), read);
            read.clear();
            again.read(PAGES, "1", (position, contents) -> read.add(position + " "
                    + new String(contents.apply("page"), StandardCharsets.UTF_8)));
            assertEquals(List.of("1 a page"), read, "the page topic read to a position an earlier store wrote");
        }
    }

    /**
     * A part of a topic is read after a message, at most as many messages as asked for, each content as the store was
     * given it, and the read says whether it reached the message that was the topic's last: also while the topic is
     * written, without waiting at its end. A store that keeps no content gives nothing and says the end was reached.
     *
     * @throws InterruptedException if the topic cannot be read
     */
    @Test
    public void thatAPartOfATopicIsReadAfterAMessageWithoutWaitingAtItsEnd() throws InterruptedException {
        try (ContentStore store = store()) {
            List<String> read = new ArrayList<>();
            List<UUID> ids = new ArrayList<>();
            Consumer<StoredMessage> each = message -> {
                read.add(message.position() + " " + text(message.content(DOCUMENT)));
                ids.add(message.id());
            };
            assertTrue(store.read(TOPIC, null, 10, each), "a topic with no message is at its end");
            refused(IllegalArgumentException.class, "no message asked for", () -> store.read(TOPIC, null, 0, each));
            refused(IllegalArgumentException.class, "an id that is not time-ordered",
                    () -> store.read(TOPIC, UUID.randomUUID(), 1, each));
            refused(IllegalArgumentException.class, "a name that is not a topic name",
                    () -> store.read(notTopics().getFirst(), null, 1, each));

            for (String position : List.of("1", "2", "3", "4", "5")) {
                store.bufferDocument(TOPIC, position, DOCUMENT, bytes("content " + position), request());
            }
            store.publish(TOPIC, "1", "2", "3", "4", "5");

            if (!keepsContent()) {
                assertTrue(store.read(TOPIC, null, 1, each), "nothing is stored, so the end is reached");
                assertEquals(List.of(), read);
                return;
            }
            assertFalse(store.read(TOPIC, null, 2, each));
            assertEquals(List.of("1 content 1", "2 content 2"), read);
            read.clear();
            assertFalse(store.read(TOPIC, ids.getLast(), 2, each));
            assertEquals(List.of("3 content 3", "4 content 4"), read);
            read.clear();
            assertTrue(store.read(TOPIC, ids.getLast(), 2, each));
            assertEquals(List.of("5 content 5"), read);
            read.clear();
            assertTrue(store.read(TOPIC, ids.getLast(), 2, each), "nothing after the last message");
            assertEquals(List.of(), read);
            assertTrue(store.read(TOPIC, null, 5, each), "exactly to the last message");
            assertEquals(5, read.size());

            // the topic is written again, and read on from where the reading stood
            UUID last = ids.getLast();
            read.clear();
            store.bufferDocument(TOPIC, "6", DOCUMENT, bytes("content 6"), request());
            store.publish(TOPIC, "6");
            assertTrue(store.read(TOPIC, last, 10, each));
            assertEquals(List.of("6 content 6"), read);
        }
    }

    /**
     * A store says whether it encrypts what it keeps.
     */
    @Test
    public void thatAStoreSaysWhetherItEncrypts() {
        try (ContentStore store = store()) {
            assertEquals(encrypts(), store.encrypted());
        }
    }

}
