package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.testkit.Message;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The records of a topic's page topic as a test reads them: each record's position and its mark, in stream order.
 *
 * @param position the record's position
 * @param mark     its mark
 */
record PageRecords(RecordPosition position, JsonNode mark) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * The records of a topic's page topic, in stream order. Every message must be a record of layout 1 with a mark.
     *
     * @param store the store
     * @param topic the topic whose page topic is read
     * @return the records
     * @throws InterruptedException when the test is interrupted
     */
    static List<PageRecords> of(ContentStore store, String topic) throws InterruptedException {
        return of(Message.read(store, topic + "-pages", Duration.ZERO));
    }

    /**
     * The records of the messages of a page topic.
     *
     * @param messages the messages
     * @return the records
     */
    static List<PageRecords> of(List<Message> messages) {
        List<PageRecords> records = new ArrayList<>();
        for (Message message : messages) {
            RecordPosition position = RecordPosition.parse(message.position());
            if (position == null) {
                throw new AssertionError("not the position of a record of layout 1: " + message.position());
            }
            try {
                records.add(new PageRecords(position, JSON.readTree(message.contents().get("mark"))));
            } catch (IOException e) {
                throw new UncheckedIOException("the mark of " + message.position() + " is not JSON", e);
            }
        }
        return records;
    }

    /**
     * The marks of the records of pages of a topic's page topic, in stream order.
     *
     * @param store the store
     * @param topic the topic whose page topic is read
     * @return the marks
     * @throws InterruptedException when the test is interrupted
     */
    static List<JsonNode> pages(ContentStore store, String topic) throws InterruptedException {
        return of(store, topic).stream().filter(written -> RecordPosition.PAGE.equals(written.position().kind()))
                .map(PageRecords::mark).toList();
    }
}
