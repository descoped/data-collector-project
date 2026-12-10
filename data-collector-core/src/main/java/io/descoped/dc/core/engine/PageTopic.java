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
 * record holds the whole state and a run reads no other ({@link TopicState}). A key's summary holds, from its
 * {@code pass} record on, where its pass started ({@value #SINCE}, the {@code streamAt} of that record), so a later
 * pass that replaces it knows what it wrote; the summary a record gives its key replaces the one before, the open
 * entry of the key with it. Paging values and the like are in the
 * mark, never in the position: no limit of a position touches them, and a store that encrypts its content encrypts
 * them.
 * <p>
 * The stream writer calls it under its lock, once every entry before the record is published
 * ({@link StreamWriter}); a refused write leaves the state as it was.
 */
final class PageTopic {

    /**
     * The content key of a record's mark.
     */
    static final String MARK = "mark";

    /**
     * The field of a summary that holds where its pass started in the stream: the {@code streamAt} of its
     * {@code pass} record.
     */
    static final String SINCE = "since";

    /**
     * The field of a summary that holds where its pass started in the page topic, for a pass that carries the time it
     * started: {@code after}, the id of the page topic's last message when the run started, and {@code count}, the
     * records the run wrote before the pass's {@code pass} record.
     */
    static final String PASS_AT = "passAt";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ContentStore contentStore;
    private final String topic;
    private final UUID after;
    private final UUID pagesAfter;
    private final long first;
    private ObjectNode state;
    private long last;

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
     * @param record    the record
     * @param published the messages the run has published to the topic so far
     * @return the record's position
     * @throws RuntimeException the store's failure when it refuses the write
     */
    RecordPosition write(PageRecord record, long published) {
        RecordPosition position = new RecordPosition(last + 1, record.kind(), record.key());
        ObjectNode streamAt = JsonNodeFactory.instance.objectNode();
        streamAt.put("after", after == null ? null : after.toString());
        streamAt.put("count", published);
        // the key's summary: where its pass started, from its pass record on; its open entry goes with its record
        ObjectNode summary = record.summary().deepCopy();
        summary.remove(TopicState.OPEN);
        if (RecordPosition.PASS.equals(record.kind())) {
            summary.set(SINCE, streamAt.deepCopy());
            if (summary.has("started")) {
                ObjectNode passAt = summary.putObject(PASS_AT);
                passAt.put("after", pagesAfter == null ? null : pagesAfter.toString());
                passAt.put("count", last - first);
            }
        } else if (state.get(record.key()) instanceof ObjectNode before) {
            for (String place : new String[]{SINCE, PASS_AT}) {
                if (before.has(place)) {
                    summary.set(place, before.get(place).deepCopy());
                }
            }
        }
        ObjectNode next = state.deepCopy();
        next.set(record.key(), summary);
        ObjectNode mark = JsonNodeFactory.instance.objectNode();
        mark.put("layout", RecordPosition.LAYOUT);
        mark.put("kind", record.kind());
        mark.put("key", record.key());
        mark.set("streamAt", streamAt);
        mark.setAll(record.fields());
        mark.set("state", next);
        contentStore.addPaginationDocument(topic, position.position(), MARK, bytes(mark), record.documentKey(),
                record.document(), record.info());
        last = position.n();
        state = next;
        return position;
    }

    private static byte[] bytes(ObjectNode mark) {
        try {
            return JSON.writeValueAsBytes(mark);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A mark is plain JSON", e);
        }
    }
}
