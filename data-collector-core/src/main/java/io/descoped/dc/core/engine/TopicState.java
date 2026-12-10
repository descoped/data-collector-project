package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.error.ExecutionException;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * What an earlier run of a worker's topic left, read when the worker starts, and the positions a run does not write
 * again, so that a resumed run never writes them twice (#71).
 * <p>
 * The worker reads two messages ({@link #read}): the last record of the page topic ({@code <topic>-pages}), whose
 * mark holds the state of every key ({@link PageTopic}), and the topic's last message, whose position is the last
 * committed entry and whose id is where the run's records count the stream from. A page topic whose last record is not
 * of layout {@value RecordPosition#LAYOUT} fails the run before anything is sent: give the run a new topic. A store
 * that keeps no content gives neither, and every run on it starts from nothing.
 * <ul>
 * <li>A feed resumes from the summary of its key when it has the same values ({@link #summary}). It starts from the
 * next page, or from the page itself when the feed ended there; the page itself is then committed.</li>
 * <li>The entries of a committed page are committed up to and including the last committed entry, in the page's
 * order, when that entry is in the page: entries after it are new, as when the source's last page has grown since.
 * When that entry is not in the page, every entry of the page is committed.</li>
 * <li>In the first page of the run that has not met the entry mark, the entries up to and including the last committed
 * entry, in the page's order, are committed. If that entry is not in the page, none is.</li>
 * </ul>
 * The rules rest on the order of the stream: the record of a page is written before any entry of a later page is
 * published (the engine's feed and writer), so a stop or a crash leaves the last committed entry in the page of the
 * last record or in the page after it, which is the first page a resumed feed reads.
 * <p>
 * Once a page has met the entry mark, it is not used again, so a source that repeats a position later is not
 * affected. A committed position that buffers no content is never taken, and a repeat of it later in the same run is
 * then not written either. Positions are compared by equality and page order only. One worker uses an instance; its
 * pages are fetched in order.
 */
public final class TopicState {

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_LONG_FOR_INTS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String STATE = "state";

    private volatile String lastEntry;
    private volatile UUID lastEntryId;
    private volatile RecordPosition lastRecord;
    private volatile ObjectNode lastMark;
    private volatile ObjectNode state = JsonNodeFactory.instance.objectNode();
    private final AtomicBoolean firstOtherPageSeen = new AtomicBoolean();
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
     * @throws ExecutionException   when the page topic's last record is not of layout {@value RecordPosition#LAYOUT}
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public void read(ContentStore contentStore, String topic) throws InterruptedException {
        lastEntry = null;
        lastEntryId = null;
        lastRecord = null;
        lastMark = null;
        state = JsonNodeFactory.instance.objectNode();
        firstOtherPageSeen.set(false);
        committed.clear();
        if (topic == null || contentStore == null || contentStore.isClosed()) {
            return;
        }
        contentStore.last(topic, message -> {
            lastEntry = message.position();
            lastEntryId = message.id();
        });
        String[] position = new String[1];
        byte[][] mark = new byte[1][];
        contentStore.last(topic + "-pages", message -> {
            position[0] = message.position();
            mark[0] = message.content(PageTopic.MARK);
        });
        if (position[0] == null) {
            return;
        }
        RecordPosition record = RecordPosition.parse(position[0]);
        ObjectNode read = record == null ? null : mark(mark[0]);
        if (read == null || !(read.get(STATE) instanceof ObjectNode readState)) {
            throw otherLayout(topic);
        }
        lastRecord = record;
        lastMark = read;
        state = readState;
    }

    /**
     * The failure of a run on a topic whose page topic another layout of dc wrote.
     *
     * @param topic the topic
     * @return the failure
     */
    static ExecutionException otherLayout(String topic) {
        return new ExecutionException("The page topic of " + topic + " was written by another layout of dc than "
                + RecordPosition.LAYOUT + ": give the run a new topic");
    }

    private static ObjectNode mark(byte[] content) {
        if (content == null) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(content);
            return node instanceof ObjectNode object && object.path("layout").asInt() == RecordPosition.LAYOUT
                    ? object : null;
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
        return lastEntry;
    }

    /**
     * The id of the topic's last message, as the worker read it: where the records of the run count the stream from.
     *
     * @return the id, or {@code null} when the topic has none
     */
    UUID lastEntryId() {
        return lastEntryId;
    }

    /**
     * The position of the page topic's last record, as the worker read it.
     *
     * @return the position, or {@code null} when the page topic has none
     */
    RecordPosition lastRecord() {
        return lastRecord;
    }

    /**
     * The mark of the page topic's last record, as the worker read it.
     *
     * @return the mark, or {@code null} when the page topic has none
     */
    ObjectNode lastMark() {
        return lastMark == null ? null : lastMark.deepCopy();
    }

    /**
     * The number of the page topic's last record: the next one is one more.
     *
     * @return the number, or 0 when the page topic has none
     */
    long lastRecordNumber() {
        return lastRecord == null ? 0 : lastRecord.n();
    }

    /**
     * The state the run starts with: the summary of every key, as the last record holds it.
     *
     * @return a copy of the state
     */
    ObjectNode initialState() {
        return state.deepCopy();
    }

    /**
     * The summary of a key, as the last record holds it.
     *
     * @param key the key
     * @return a copy of the summary, or {@code null} when the state has none
     */
    ObjectNode summary(String key) {
        return state.get(key) instanceof ObjectNode summary ? summary.deepCopy() : null;
    }

    /**
     * The committed positions among a page's entries.
     *
     * @param committedPage     whether the page is the last complete page of an earlier run, which a feed resumed at
     * @param expectedPositions the page's entry positions, in the page's order
     * @return the committed positions, empty if none
     */
    public Set<String> committedInPage(boolean committedPage, List<String> expectedPositions) {
        Set<String> inPage;
        String entry = lastEntry;
        int index = entry == null ? -1 : expectedPositions.indexOf(entry);
        if (committedPage) {
            if (index < 0) {
                // the last committed entry is in the next page
                inPage = new LinkedHashSet<>(expectedPositions);
            } else {
                // the page may have grown: what follows the last committed entry is new
                inPage = new LinkedHashSet<>(expectedPositions.subList(0, index + 1));
                firstOtherPageSeen.set(true);
            }
        } else if (!firstOtherPageSeen.compareAndSet(false, true)) {
            inPage = Set.of();
        } else {
            inPage = index < 0 ? Set.of() : new LinkedHashSet<>(expectedPositions.subList(0, index + 1));
        }
        committed.addAll(inPage);
        return inPage;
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
