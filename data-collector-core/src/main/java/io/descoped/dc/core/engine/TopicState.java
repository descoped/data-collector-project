package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.api.error.RunFailedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What an earlier run of a worker's topic left, read when the worker starts, and the positions a run does not write
 * again, so that a resumed run never writes them twice (#71).
 * <p>
 * The worker reads two messages ({@link #read}): the last record of the page topic ({@code <topic>-pages}), whose
 * mark holds the state of every key ({@link PageTopic}), and the topic's last message, whose position is the last
 * committed entry and whose id is where the run's records count the stream from. A page topic whose last record is not
 * of layout {@value RecordPosition#LAYOUT}, and a topic with messages whose page topic has no record, fail the run
 * before anything is sent: give the run a new topic. A store that keeps no content gives neither, and every run on it
 * starts from nothing.
 * <p>
 * Each listing resumes by the summary of its own key ({@link #summary}, {@link Listing}). The topic may hold entries
 * after the last record for one page only, the <em>open page</em>: the page after the last record of a listing in a
 * pass, which the last record names. Its key gets the last committed entry as its {@code open} entry in the state the
 * run starts with ({@link #initialState}), and keeps it until it writes a record, so a later run that writes other
 * listings first still knows it. A listing that replaces a pass an earlier run did not end reads back what that pass
 * wrote ({@link #writtenSince}).
 * <p>
 * The positions a run does not write again are committed ({@link #commit}) when a page meets them, and each is taken
 * once by the entry that would publish it ({@link #take}): when the entry is skipped without running, or when one
 * that runs is written. A committed position whose entry runs and buffers no content is never taken, and a repeat of
 * it later in the same run is then not written either. Positions are compared by equality and
 * order only. One worker uses an instance.
 */
public final class TopicState {

    /**
     * The page topic of a topic, {@code <topic>-pages}, where a run keeps its records and page documents.
     *
     * @param topic the topic
     * @return the name of its page topic
     */
    public static String pageTopic(String topic) {
        return topic + PageTopic.SUFFIX;
    }

    /**
     * The field of a summary that holds the open entry of its key.
     */
    static final String OPEN = "open";

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_LONG_FOR_INTS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String STATE = "state";
    // the bytes of the hash a record keeps of a position: 128 bits
    private static final int HASH_BYTES = 16;

    // what the worker read when the run started, replaced whole by each read
    private final AtomicReference<Read> read = new AtomicReference<>(Read.NONE);
    private final AtomicBoolean firstBatchSeen = new AtomicBoolean();
    // the committed positions of the pages seen, each taken once by the entry that would publish it
    private final Set<String> committed = ConcurrentHashMap.newKeySet();

    /**
     * A state with nothing read: a run from nothing; {@link #read(ContentStore, String)} reads it.
     */
    public TopicState() {
        // nothing read until read
    }

    /**
     * Reads what an earlier run left: the last record of the page topic and the topic's last message.
     *
     * @param contentStore the content store
     * @param topic        the topic, or {@code null} if the worker publishes to none
     * @throws RunFailedException   when the page topic's last record is not of layout {@value RecordPosition#LAYOUT},
     *                              or the topic has messages and its page topic has no record
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public void read(ContentStore contentStore, String topic) throws InterruptedException {
        read.set(Read.NONE);
        firstBatchSeen.set(false);
        committed.clear();
        if (topic == null || contentStore == null || contentStore.isClosed()) {
            return;
        }
        String[] entry = new String[1];
        UUID[] entryId = new UUID[1];
        contentStore.last(topic, message -> {
            entry[0] = message.position();
            entryId[0] = message.id();
        });
        String[] position = new String[1];
        byte[][] mark = new byte[1][];
        UUID[] recordId = new UUID[1];
        contentStore.last(topic + PageTopic.SUFFIX, message -> {
            position[0] = message.position();
            mark[0] = message.content(PageTopic.MARK);
            recordId[0] = message.id();
        });
        if (position[0] == null) {
            if (entry[0] != null) {
                // every entry is of a listing or a crawl, whose record comes before it
                throw otherLayout(topic);
            }
            read.set(new Read(contentStore, topic, null, null, null, null, null, Read.NONE.state()));
            return;
        }
        RecordPosition lastPosition = RecordPosition.parse(position[0]);
        if (lastPosition == null) {
            throw otherLayout(topic);
        }
        JsonNode lastNode = json(mark[0]);
        if (lastNode == null) {
            // the position is of this layout, which no other layout writes, and the mark is no JSON at all: the store
            // gives it in another form than dc wrote it, such as encrypted content read without its key
            throw unreadable(topic);
        }
        ObjectNode lastMark = ofThisLayout(lastNode);
        if (lastMark == null || !(lastMark.get(STATE) instanceof ObjectNode readState)) {
            throw otherLayout(topic);
        }
        read.set(new Read(contentStore, topic, entry[0], entryId[0], lastPosition, recordId[0], lastMark, readState));
    }

    // what a run read when it started: the topic's last message and the page topic's last record; its nodes are
    // never changed, and given out as copies
    private record Read(ContentStore contentStore, String topic, String lastEntry, UUID lastEntryId,
                        RecordPosition lastRecord, UUID lastRecordId, ObjectNode lastMark, ObjectNode state) {

        static final Read NONE = new Read(null, null, null, null, null, null, null,
                JsonNodeFactory.instance.objectNode());
    }

    /**
     * The failure of a run on a topic whose page topic another layout of dc wrote.
     *
     * @param topic the topic
     * @return the failure
     */
    static RunFailedException otherLayout(String topic) {
        return new RunFailedException("The page topic of " + topic + " was written by another layout of dc than "
                + RecordPosition.LAYOUT + ": give the run a new topic");
    }

    /**
     * The failure of a run on a topic whose page topic's last record has a position of this layout and a mark that
     * is no JSON: the content store gives it in another form than dc wrote it.
     *
     * @param topic the topic
     * @return the failure
     */
    static RunFailedException unreadable(String topic) {
        return new RunFailedException("The last record of the page topic of " + topic + " cannot be read as dc wrote"
                + " it: the content store gives it in another form, such as encrypted content read without its key."
                + " Read the topic with the configuration that wrote it");
    }

    private static ObjectNode mark(byte[] content) {
        return ofThisLayout(json(content));
    }

    private static ObjectNode ofThisLayout(JsonNode node) {
        return node instanceof ObjectNode object && object.path("layout").asInt() == RecordPosition.LAYOUT
                ? object : null;
    }

    // the content of a mark as JSON, or null when it is none or no JSON
    private static JsonNode json(byte[] content) {
        if (content == null) {
            return null;
        }
        try {
            return JSON.readTree(content);
        } catch (IOException _) {
            return null;
        }
    }

    /**
     * The position of the topic's last message, the last committed entry, as the worker read it.
     *
     * @return the position, or {@code null} when the topic has none
     */
    public String lastEntry() {
        return read.get().lastEntry();
    }

    /**
     * The id of the topic's last message, as the worker read it: where the records of the run count the stream from.
     *
     * @return the id, or {@code null} when the topic has none
     */
    UUID lastEntryId() {
        return read.get().lastEntryId();
    }

    /**
     * The position of the page topic's last record, as the worker read it.
     *
     * @return the position, or {@code null} when the page topic has none
     */
    public RecordPosition lastRecord() {
        return read.get().lastRecord();
    }

    /**
     * The id of the page topic's last message, as the worker read it: where a pass's {@code passAt} counts from, and
     * where a read of the records a run wrote starts after.
     *
     * @return the id, or {@code null} when the page topic has none
     */
    public UUID lastRecordId() {
        return read.get().lastRecordId();
    }

    /**
     * The hashes of the positions a key's {@code page} records released after a place in the page topic, to its last
     * record as the worker read it: what a pass listed, written or skipped, which an overlapping pass after it skips.
     * The place is where the pass's {@code pass} record was written ({@code passAt}): the messages after the message
     * {@code after} (all, when it is {@code null}), less the first {@code count} of them. A page of more than
     * {@value Listing#MOST_RELEASED} positions lists none.
     *
     * @param passAt the place
     * @param key    the key
     * @return the hashes ({@link #hash})
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    Set<String> releasedSince(JsonNode passAt, String key) throws InterruptedException {
        Set<String> released = new HashSet<>();
        Read now = read.get();
        if (now.lastRecordId() == null || passAt == null || !passAt.isObject()) {
            return released;
        }
        UUID after = passAt.path(PageTopic.AFTER).isTextual() ? UUID.fromString(passAt.get(PageTopic.AFTER).asText()) : null;
        if (now.lastRecordId().equals(after)) {
            return released;
        }
        AtomicLong skip = new AtomicLong(passAt.path(PageTopic.COUNT).asLong());
        now.contentStore().read(now.topic() + PageTopic.SUFFIX, after, now.lastRecordId(), message -> {
            if (skip.getAndDecrement() > 0) {
                return;
            }
            RecordPosition written = RecordPosition.parse(message.position());
            if (written == null || !key.equals(written.key()) || !RecordPosition.PAGE.equals(written.kind())) {
                return;
            }
            ObjectNode mark = mark(message.content(PageTopic.MARK));
            if (mark != null && mark.path(STATE).path(key).get(Listing.RELEASED) instanceof ArrayNode hashes) {
                hashes.forEach(hash -> released.add(hash.asText()));
            }
        });
        return released;
    }

    /**
     * A document a record kept beside it, with the manifest of the record's message.
     *
     * @param content  the document, or {@code null} when the message has none under its key
     * @param manifest the manifest, or {@code null} when the message has none
     */
    public record Kept(byte[] content, byte[] manifest) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Kept(byte[] otherContent, byte[] otherManifest)
                    && Arrays.equals(content, otherContent) && Arrays.equals(manifest, otherManifest);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(content) + Arrays.hashCode(manifest);
        }

        @Override
        public String toString() {
            return "Kept[content=" + (content == null ? "null" : content.length + " bytes") + ", manifest="
                    + (manifest == null ? "null" : manifest.length + " bytes") + "]";
        }
    }

    /**
     * The document a record of a key kept beside it, read back from the page topic with the manifest of its message:
     * the record at a place, as the summary of its key says it ({@link PageTopic#RECORD_AT}): the first record of the
     * key after the message {@code after} (the first of the page topic, when it is {@code null}), less the first
     * {@code count} messages.
     *
     * @param at          the place
     * @param key         the key
     * @param documentKey the content key of the document
     * @return the document and the manifest, or {@code null} when the page topic does not hold the record
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public Kept document(JsonNode at, String key, String documentKey) throws InterruptedException {
        Read now = read.get();
        if (now.lastRecordId() == null || at == null || !at.isObject()) {
            return null;
        }
        UUID after = at.path(PageTopic.AFTER).isTextual() ? UUID.fromString(at.get(PageTopic.AFTER).asText()) : null;
        if (now.lastRecordId().equals(after)) {
            return null;
        }
        AtomicLong skip = new AtomicLong(at.path(PageTopic.COUNT).asLong());
        Kept[] found = new Kept[1];
        now.contentStore().read(now.topic() + PageTopic.SUFFIX, after, now.lastRecordId(), message -> {
            if (skip.getAndDecrement() > 0 || found[0] != null) {
                return;
            }
            RecordPosition written = RecordPosition.parse(message.position());
            if (written != null && key.equals(written.key())) {
                found[0] = new Kept(message.content(documentKey), message.content(MetadataContent.CONTENT_KEY));
            }
        });
        return found[0];
    }

    /**
     * The mark of the page topic's last record, as the worker read it.
     *
     * @return the mark, or {@code null} when the page topic has none
     */
    public ObjectNode lastMark() {
        ObjectNode lastMark = read.get().lastMark();
        return lastMark == null ? null : lastMark.deepCopy();
    }

    /**
     * The number of the page topic's last record: the next one is one more.
     *
     * @return the number, or 0 when the page topic has none
     */
    long lastRecordNumber() {
        RecordPosition lastRecord = read.get().lastRecord();
        return lastRecord == null ? 0 : lastRecord.n();
    }

    /**
     * The state the run starts with: the summary of every key, as the last record holds it, and the open entry of the
     * key whose page the last record leaves open: a listing in a pass whose last record is its {@code pass}, or a
     * feed's {@code page} with a next page. Its open entry is the topic's last entry.
     *
     * @return a copy of the state
     */
    ObjectNode initialState() {
        Read now = read.get();
        ObjectNode initial = now.state().deepCopy();
        if (now.lastRecord() != null && initial.get(now.lastRecord().key()) instanceof ObjectNode summary
                && !summary.has(OPEN) && Listing.isOpen(summary)) {
            summary.put(OPEN, now.lastEntry());
        }
        return initial;
    }

    /**
     * The summary of a key, as the run starts with it ({@link #initialState}).
     *
     * @param key the key
     * @return a copy of the summary, or {@code null} when the state has none
     */
    public ObjectNode summary(String key) {
        return initialState().get(key) instanceof ObjectNode summary ? summary : null;
    }

    /**
     * The hashes of the positions the topic holds after a place in its stream, to its last message as the worker read
     * it: what a pass wrote that a later pass replaces. The place is where a record was written ({@code streamAt}): the
     * messages after the message {@code after} (all, when it is {@code null}), less the first {@code count} of them.
     *
     * @param since the place
     * @return the hashes ({@link #hash})
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public Set<String> writtenSince(JsonNode since) throws InterruptedException {
        Set<String> written = new HashSet<>();
        Read now = read.get();
        if (now.lastEntryId() == null || since == null || !since.isObject()) {
            return written;
        }
        UUID after = since.path(PageTopic.AFTER).isTextual() ? UUID.fromString(since.get(PageTopic.AFTER).asText()) : null;
        if (now.lastEntryId().equals(after)) {
            return written;
        }
        AtomicLong skip = new AtomicLong(since.path(PageTopic.COUNT).asLong());
        now.contentStore().read(now.topic(), after, now.lastEntryId(), message -> {
            if (skip.getAndDecrement() <= 0) {
                written.add(hash(message.position()));
            }
        });
        return written;
    }

    /**
     * The hash a record keeps of a position: the first 128 bits of its SHA-256, in base64 without padding.
     *
     * @param position the position
     * @return the hash, 22 characters
     */
    public static String hash(String position) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(position.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, HASH_BYTES));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    /**
     * Commits positions of a page: each is taken once by the entry that would publish it.
     *
     * @param positions the positions
     */
    public void commit(Collection<String> positions) {
        committed.addAll(positions);
    }

    /**
     * The committed positions among the entries of a crawl's first batch: those up to and including the topic's last
     * entry, in the batch's order, when the entry is in it; none when it is not, and none in any later batch.
     *
     * @param expectedPositions the batch's positions, in its order
     * @return the committed positions, empty if none
     */
    public Set<String> committedInFirstBatch(List<String> expectedPositions) {
        if (!firstBatchSeen.compareAndSet(false, true)) {
            return Set.of();
        }
        Set<String> inBatch = upTo(read.get().lastEntry(), expectedPositions);
        committed.addAll(inBatch);
        return inBatch;
    }

    /**
     * The positions of a page up to and including one, in the page's order.
     *
     * @param entry     the position, or {@code null}
     * @param positions the page's positions, in its order
     * @return the positions, empty when the entry is not in the page
     */
    static Set<String> upTo(String entry, List<String> positions) {
        int index = entry == null ? -1 : positions.indexOf(entry);
        return index < 0 ? Set.of() : new LinkedHashSet<>(positions.subList(0, index + 1));
    }

    /**
     * Takes a position that a page found committed: true once for it, so that it is completed without being written.
     *
     * @param position the position
     * @return true if it is committed
     */
    public boolean take(String position) {
        return committed.remove(position);
    }
}
