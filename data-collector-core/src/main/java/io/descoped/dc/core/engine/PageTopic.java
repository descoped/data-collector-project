package io.descoped.dc.core.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;

import java.util.UUID;

/**
 * The one writer of a topic's page topic ({@code <topic>-pages}) in layout {@value RecordPosition#LAYOUT}: it numbers
 * each record, one more than the record before it, gives it its position ({@link RecordPosition}) and writes its mark,
 * the content under {@value #MARK}, with the document beside it, if any, under its own key.
 * <p>
 * The mark is a JSON object: {@code layout}, {@code kind} and {@code key}, as the position has them; {@code streamAt},
 * where the topic's stream is when the record is written: {@code after}, the id of the topic's last message when the
 * run started ({@code null} for a topic that had none), and {@code count}, the messages the run has published to the
 * topic since, so the record's place in the stream is known exactly, by a message id and not by a position, which a
 * topic may hold twice; then the fields of its kind; and {@code state}, the latest summary of every key, so the last
 * record holds the whole state and a run reads no other ({@link TopicState}). A key's summary holds where its last
 * record is in the stream ({@value #STREAM_AT}), so a listing that goes on in its pass knows what its open page wrote,
 * and, from its {@code pass} record on, where its pass started ({@value #SINCE}, the {@code streamAt} of that record),
 * so a later pass that replaces it knows what it wrote; the summary a record gives its key replaces the one before.
 * The summary of a walk's key holds, from the last record of its latest checkpoint on, where
 * that checkpoint starts ({@value #CHECKPOINT}: {@code after}, the id of the page topic's last message before its
 * first record, which the page topic asks the store for when it writes that record, and {@code n}, the number of that
 * record), so a run reads the records of the walk from there and no earlier; a checkpoint of several records is named
 * only once its last is written. Paging values and the like are in the
 * mark, never in the position: no limit of a position touches them, and a store that encrypts its content encrypts
 * them.
 * <p>
 * The stream writer calls it under its lock, once every entry before the record is published
 * ({@link StreamWriter}); a refused write leaves the state as it was.
 */
public final class PageTopic {

    /**
     * The content key of a record's mark.
     */
    public static final String MARK = "mark";

    /**
     * The field of a summary that holds where its pass started in the stream: the {@code streamAt} of its
     * {@code pass} record.
     */
    static final String SINCE = "since";

    /**
     * The field of a summary that holds where its key's last record is in the stream: the {@code streamAt} of that
     * record, after which the topic holds the entries of the key's open page.
     */
    static final String STREAM_AT = "streamAt";

    /**
     * The field of a summary that holds where its pass started in the page topic, for a pass that carries the time it
     * started: {@code after}, the id of the page topic's last message when the run started, and {@code count}, the
     * records the run wrote before the pass's {@code pass} record.
     */
    static final String PASS_AT = "passAt";

    /**
     * The field of a walk's summary that holds where its latest checkpoint starts in the page topic.
     */
    public static final String CHECKPOINT = "checkpoint";

    /**
     * The field of a journey's summary that says where its record with a document beside it is in the page topic: as
     * {@value #PASS_AT} says it, so the document is read back from there.
     */
    public static final String RECORD_AT = "recordAt";

    /**
     * What the page topic's name has after the topic's: the name of the topic that holds the stream's records.
     */
    public static final String SUFFIX = "-pages";

    /**
     * The field of a position in the stream that holds the id of the topic's last message at it.
     */
    public static final String AFTER = "after";

    /**
     * The field of a position in the stream that holds the messages the run had published at it.
     */
    static final String COUNT = "count";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ContentStore contentStore;
    private final String topic;
    private final UUID after;
    private final UUID pagesAfter;
    private final long first;
    private ObjectNode state;
    private long last;
    // where the checkpoint being written starts: the page topic's last message before its first record, and its number
    private ObjectNode opened;

    /**
     * The page topic of a run.
     *
     * @param contentStore the content store
     * @param topic        the topic whose page topic it is
     * @param state        what the run read when it started
     */
    PageTopic(ContentStore contentStore, String topic, TopicState state) {
        this.contentStore = contentStore;
        this.topic = topic;
        this.after = state.lastEntryId();
        this.pagesAfter = state.lastRecordId();
        this.state = state.initialState();
        this.last = state.lastRecordNumber();
        this.first = last;
    }

    /**
     * Writes a record, numbered after the last one, with the whole state.
     *
     * @param pageRecord the record
     * @param published the messages the run has published to the topic so far
     * @return the record's position
     * @throws RuntimeException the store's failure when it refuses the write
     */
    RecordPosition write(PageRecord pageRecord, long published) {
        RecordPosition position = new RecordPosition(last + 1, pageRecord.kind(), pageRecord.key());
        ObjectNode opening = pageRecord.checkpoint().opens() ? anchor(position.n()) : opened;
        ObjectNode streamAt = JsonNodeFactory.instance.objectNode();
        streamAt.put(AFTER, after == null ? null : after.toString());
        streamAt.put(COUNT, published);
        ObjectNode next = state.deepCopy();
        next.set(pageRecord.key(), summary(pageRecord, streamAt, opening));
        ObjectNode mark = JsonNodeFactory.instance.objectNode();
        mark.put("layout", RecordPosition.LAYOUT);
        mark.put("kind", pageRecord.kind());
        mark.put("key", pageRecord.key());
        mark.set("streamAt", streamAt);
        mark.setAll(pageRecord.fields());
        mark.set("state", next);
        contentStore.addPaginationDocument(topic, position.position(), MARK, bytes(mark), pageRecord.documentKey(),
                pageRecord.document(), pageRecord.info());
        last = position.n();
        state = next;
        opened = pageRecord.checkpoint().closes() ? null : opening;
        return position;
    }

    // the key's summary: where its last record is in the stream, and where its pass started, from its pass record on
    private ObjectNode summary(PageRecord pageRecord, ObjectNode streamAt, ObjectNode opening) {
        ObjectNode summary = pageRecord.summary().deepCopy();
        summary.set(STREAM_AT, streamAt.deepCopy());
        ObjectNode before = state.get(pageRecord.key()) instanceof ObjectNode earlier ? earlier : null;
        if (RecordPosition.PASS.equals(pageRecord.kind())) {
            if (!summary.has(SINCE)) {
                // a pass that replaces another keeps where that one started (Listing)
                summary.set(SINCE, streamAt.deepCopy());
            }
            if (summary.has("started")) {
                pagesAt(summary, PASS_AT);
            }
        } else {
            keep(summary, before, SINCE, PASS_AT);
        }
        if (RecordPosition.JOURNEY.equals(pageRecord.kind()) && pageRecord.document() != null) {
            pagesAt(summary, RECORD_AT);
        }
        if (pageRecord.checkpoint().closes() && opening != null) {
            summary.set(CHECKPOINT, opening.deepCopy());
        } else {
            keep(summary, before, CHECKPOINT);
        }
        return summary;
    }

    // what the key's summary before held at each place, where it held one, kept in the new summary
    private static void keep(ObjectNode summary, ObjectNode before, String... places) {
        if (before == null) {
            return;
        }
        for (String place : places) {
            if (before.has(place)) {
                summary.set(place, before.get(place).deepCopy());
            }
        }
    }

    // where in the page topic a record is: after the message the topic had last as the run began, and after how many
    // records this run wrote before it
    private void pagesAt(ObjectNode summary, String place) {
        ObjectNode at = summary.putObject(place);
        at.put(AFTER, pagesAfter == null ? null : pagesAfter.toString());
        at.put(COUNT, last - first);
    }

    // where a checkpoint whose first record is numbered n starts: after the page topic's last message now
    private ObjectNode anchor(long n) {
        UUID[] lastId = new UUID[1];
        try {
            contentStore.last(topic + SUFFIX, message -> lastId[0] = message.id());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while the page topic's last record was read", e);
        }
        ObjectNode anchor = JsonNodeFactory.instance.objectNode();
        anchor.put(AFTER, lastId[0] == null ? null : lastId[0].toString());
        anchor.put("n", n);
        return anchor;
    }

    private static byte[] bytes(ObjectNode mark) {
        try {
            return JSON.writeValueAsBytes(mark);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A mark is plain JSON", e);
        }
    }
}
