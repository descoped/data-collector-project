package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.fetch.FetchInfo;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a worker reads when it starts: the last record of the page topic, whose mark holds the state of every key, and
 * the topic's last message; and which positions of the pages it then reads are committed.
 */
class TopicStateTest {

    static final String VALUES = MarkValues.hash(Map.of());
    static final FetchInfo REQUEST = FetchInfo.http(List.of(), null, -1, Map.of(), Map.of(), -1);

    static List<String> page(int first) {
        return IntStream.range(first, first + 10).mapToObj(String::valueOf).toList();
    }

    static ContentStore memory() {
        return ContentStoreInitializer.open("rawdata", Map.of("rawdata.client.provider", "memory"));
    }

    // a state whose topic's last entry is the one given, after a record of the page topic
    static TopicState lastEntry(String entry) throws InterruptedException {
        ContentStore store = memory();
        TopicState empty = new TopicState();
        empty.read(store, "topic");
        new PageTopic(store, "topic", empty).write(pageRecord("a", 1L, null), 0);
        store.bufferDocument("topic", entry, "entry", new byte[1], REQUEST);
        store.publish("topic", entry);
        TopicState state = new TopicState();
        state.read(store, "topic");
        return state;
    }

    // the entries of a page up to one, in the page's order; none when it is not in the page
    @Test
    void thatAPageIsCommittedUpToAnEntry() {
        assertEquals(Set.of("11", "12", "13"), TopicState.upTo("13", page(11)));
        assertEquals(Set.of(), TopicState.upTo("23", page(11)));
        assertEquals(Set.of(), TopicState.upTo(null, page(11)));
    }

    // a crawl's first batch after the last commit meets the topic's last entry; a later batch does not
    @Test
    void thatTheFirstBatchOfACrawlMeetsTheLastEntry() throws InterruptedException {
        TopicState state = lastEntry("23");
        assertEquals(Set.of("21", "22", "23"), state.committedInFirstBatch(page(21)));
        assertEquals(Set.of(), state.committedInFirstBatch(List.of("23", "31")));
    }

    @Test
    void thatNothingIsCommittedWhenTheLastEntryIsNotInTheFirstBatch() throws InterruptedException {
        TopicState state = lastEntry("23");
        assertEquals(Set.of(), state.committedInFirstBatch(page(24)));
        assertEquals(Set.of(), state.committedInFirstBatch(List.of("23", "34")));
    }

    @Test
    void thatACommittedPositionIsTakenOnce() throws InterruptedException {
        TopicState state = lastEntry("23");
        state.commit(List.of("21", "22"));
        assertTrue(state.take("22"));
        assertFalse(state.take("22"));
        assertFalse(state.take("24"));
    }

    // the hash a record keeps of a position: 128 bits, 22 characters, the same for the same position
    @Test
    void thatAPositionIsHashedTo128Bits() {
        assertEquals(22, TopicState.hash("1").length());
        assertEquals(TopicState.hash("1"), TopicState.hash("1"));
        assertNotEquals(TopicState.hash("1"), TopicState.hash("2"));
    }

    // the last record's mark holds the state of every key; the topic's last message is the last entry
    @Test
    void thatTheStateIsReadFromTheLastRecord() throws InterruptedException {
        try (ContentStore store = memory()) {
            TopicState empty = new TopicState();
            empty.read(store, "topic");
            new PageTopic(store, "topic", empty).write(pageRecord("a", 1L, 2L), 0);
            store.bufferDocument("topic", "23", "entry", new byte[1], REQUEST);
            store.publish("topic", "23");
            TopicState first = new TopicState();
            first.read(store, "topic");
            new PageTopic(store, "topic", first).write(pageRecord("b", "x", null), 0);

            TopicState state = new TopicState();
            state.read(store, "topic");
            assertEquals("23", state.lastEntry());
            assertEquals(new RecordPosition(2, RecordPosition.PAGE, "b"), state.lastRecord());
            assertEquals(2, state.lastRecordNumber());
            assertEquals(2L, MarkValues.value(state.summary("a").get("next")));
            assertEquals("x", MarkValues.value(state.summary("b").get("page")));
            assertNull(state.summary("c"), "a key the state does not have");
            assertEquals(0, state.lastMark().path("streamAt").path("count").asInt());
            assertEquals(first.lastEntryId().toString(), state.lastMark().path("streamAt").path("after").asText(),
                    "the id of the topic's last message when the run started");
            assertEquals(first.lastEntryId(), state.lastEntryId());
            assertEquals("23", first.summary("a").path("open").asText(),
                    "the key of the last record, in a pass, has the topic's last entry as its open entry");
            assertEquals("23", state.summary("a").path("open").asText(),
                    "the open entry stays with its key until the key writes a record");
            assertTrue(state.summary("b").path("open").isMissingNode(),
                    "a key whose page the last record does not leave open has no open entry");
        }
    }

    // a topic with messages whose page topic has no record fails the run before anything is sent
    @Test
    void thatATopicWithoutARecordIsRefused() {
        try (ContentStore store = memory()) {
            store.bufferDocument("topic", "23", "entry", new byte[1], REQUEST);
            store.publish("topic", "23");
            TopicState state = new TopicState();
            ExecutionException refused = assertThrows(ExecutionException.class, () -> state.read(store, "topic"));
            assertTrue(refused.getMessage().contains("give the run a new topic"), refused.getMessage());
        }
    }

    // a pass that replaces one not ended reads back what that pass wrote: the messages after its place in the stream
    @Test
    void thatWhatAPassWroteIsReadBack() throws InterruptedException {
        try (ContentStore store = memory()) {
            TopicState before = new TopicState();
            before.read(store, "topic");
            new PageTopic(store, "topic", before).write(pageRecord("b", 1L, null), 0);
            for (String position : List.of("1", "2", "3", "4", "5")) {
                store.bufferDocument("topic", position, "entry", new byte[1], REQUEST);
                store.publish("topic", position);
            }
            UUID after = null;
            ObjectNode pass = JsonNodeFactory.instance.objectNode();
            pass.put("kind", "feed");
            pass.put("at", RecordPosition.PASS);
            new PageTopic(store, "topic", before).write(new PageRecord(RecordPosition.PASS, "a",
                    JsonNodeFactory.instance.objectNode(), pass, null, null, null), 3);
            TopicState state = new TopicState();
            state.read(store, "topic");

            ObjectNode since = JsonNodeFactory.instance.objectNode();
            since.put("after", after == null ? null : after.toString());
            since.put("count", 3);
            assertEquals(Set.of(TopicState.hash("4"), TopicState.hash("5")), state.writtenSince(since));
            assertEquals(state.writtenSince(since), state.writtenSince(state.summary("a").get("since")),
                    "the place of a key's pass is the streamAt of its pass record");
        }
    }

    static PageRecord pageRecord(String key, Object page, Object next) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put("values", VALUES);
        fields.set("page", MarkValues.json(page));
        fields.set("next", MarkValues.json(next));
        ObjectNode summary = fields.deepCopy();
        summary.put("kind", "feed");
        summary.put("at", RecordPosition.PAGE);
        return new PageRecord(RecordPosition.PAGE, key, fields, summary, "page",
                "a page".getBytes(StandardCharsets.UTF_8), REQUEST);
    }

    // a page topic written by another layout of dc fails the run before anything is sent
    @Test
    void thatAPageTopicOfAnotherLayoutIsRefused() {
        try (ContentStore store = memory()) {
            store.addPaginationDocument("topic", "{\"feed\":\"loop\",\"values\":\"" + VALUES
                    + "\",\"page\":1,\"next\":2}", null, null, "page", new byte[1], REQUEST);
            TopicState state = new TopicState();
            ExecutionException refused = assertThrows(ExecutionException.class, () -> state.read(store, "topic"));
            assertTrue(refused.getMessage().contains("give the run a new topic"), refused.getMessage());
        }
    }

    // a record of this layout whose mark the store gives as no JSON, as a store without the key gives an encrypted
    // topic, fails the run before anything is sent, and the failure says so; it does not send the operator to a new
    // topic, which would be written in clear beside the encrypted one
    @Test
    void thatARecordTheStoreGivesInAnotherFormIsRefused() {
        try (ContentStore store = memory()) {
            byte[] ciphertext = {3, 11, 'c', 'o', 'n', 't', 'e', 'n', 't', '-', 'k', 'e', 'y', (byte) 0x9c, (byte) 0xe1, 0};
            store.addPaginationDocument("topic", new RecordPosition(1, RecordPosition.PAGE, "a1b2c3d4e5f60718")
                    .position(), PageTopic.MARK, ciphertext, "page", new byte[1], REQUEST);
            TopicState state = new TopicState();
            ExecutionException refused = assertThrows(ExecutionException.class, () -> state.read(store, "topic"));
            assertTrue(refused.getMessage().contains("cannot be read as dc wrote it"), refused.getMessage());
            assertTrue(refused.getMessage().contains("encrypted content read without its key"), refused.getMessage());
            assertFalse(refused.getMessage().contains("new topic"), refused.getMessage());
        }
    }

    // a store that keeps no content gives no last record and no last message: a run on it starts from nothing
    @Test
    void thatAStoreThatKeepsNoContentGivesNothing() throws InterruptedException {
        try (ContentStore store = ContentStoreInitializer.open("discarding", Map.of())) {
            store.bufferDocument("topic", "23", "entry", new byte[1], REQUEST);
            store.publish("topic", "23");
            TopicState state = new TopicState();
            state.read(store, "topic");
            assertNull(state.lastEntry());
            assertNull(state.lastRecord());
            assertEquals(Set.of(), state.committedInFirstBatch(page(21)));
        }
    }

    // a record's position is a JSON object of layout 1 that reads back as itself; another form is none
    @Test
    void thatARecordPositionReadsBack() {
        RecordPosition position = new RecordPosition(42, RecordPosition.PAGE, "a1b2c3d4e5f60718");
        assertEquals("{\"layout\":1,\"n\":42,\"kind\":\"page\",\"key\":\"a1b2c3d4e5f60718\"}", position.position());
        assertEquals(position, RecordPosition.parse(position.position()));
        for (String other : List.of("11", "{", "{\"feed\":\"f\",\"values\":\"v\",\"page\":1,\"next\":null}",
                "{\"layout\":2,\"n\":1,\"kind\":\"page\",\"key\":\"k\"}", "{\"layout\":1,\"n\":0,\"kind\":\"page\","
                        + "\"key\":\"k\"}", "{\"layout\":1,\"n\":1,\"kind\":2,\"key\":\"k\"}")) {
            assertNull(RecordPosition.parse(other), other);
        }
        assertNull(RecordPosition.parse(null));
    }

    // a paging value keeps its type in a mark
    @Test
    void thatAPagingValueKeepsItsType() {
        for (Object value : new Object[]{1L, "a", new BigDecimal("1.5"), true, null}) {
            assertEquals(value, MarkValues.value(MarkValues.json(value)), String.valueOf(value));
        }
        assertEquals(2L, MarkValues.value(MarkValues.json(2)));
    }

    // the hash of the values does not depend on their order, and tells a null value from an empty one
    @Test
    void thatTheHashIsOfTheNamesAndValues() {
        Map<String, String> ab = new LinkedHashMap<>();
        ab.put("a", "1");
        ab.put("b", "2");
        Map<String, String> ba = new LinkedHashMap<>();
        ba.put("b", "2");
        ba.put("a", "1");
        assertEquals(MarkValues.hash(ab), MarkValues.hash(ba));
        assertEquals(16, MarkValues.hash(ab).length());
        Map<String, String> nothing = new LinkedHashMap<>();
        nothing.put("a", null);
        assertNotEquals(MarkValues.hash(Map.of("a", "")), MarkValues.hash(nothing));
        assertEquals("e3b0c44298fc1c14", MarkValues.hash(Map.of()), "the hash of no value");
        assertEquals(16, MarkValues.key("feed", "loop").length());
        assertNotEquals(MarkValues.key("feed", "loop"), MarkValues.key("list", "loop"));
    }
}
