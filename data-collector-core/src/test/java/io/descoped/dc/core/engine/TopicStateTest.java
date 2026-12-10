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

    // a state whose topic's last entry is the one given
    static TopicState lastEntry(String entry) throws InterruptedException {
        ContentStore store = memory();
        store.bufferDocument("topic", entry, "entry", new byte[1], REQUEST);
        store.publish("topic", entry);
        TopicState state = new TopicState();
        state.read(store, "topic");
        return state;
    }

    // the feed ended at the page 2 (entries 11-20); the last entry is 13: the page has grown since, so what follows 13
    // is new
    @Test
    void thatAPageTheFeedEndedAtIsCommittedUpToTheLastEntry() throws InterruptedException {
        TopicState state = lastEntry("13");
        assertEquals(Set.of("11", "12", "13"), state.committedInPage(true, page(11)));
        // the mark is used: a later page is not affected
        assertEquals(Set.of(), state.committedInPage(false, List.of("13", "21")));
    }

    // a page the feed ended at whose entries the topic has all, its last entry later: every entry is committed
    @Test
    void thatAPageWhoseLastEntryIsLaterIsCommittedWhole() throws InterruptedException {
        TopicState state = lastEntry("23");
        assertEquals(Set.copyOf(page(11)), state.committedInPage(true, page(11)));
        assertEquals(Set.of("21", "22", "23"), state.committedInPage(false, page(21)));
        assertEquals(Set.of(), state.committedInPage(false, List.of("23", "31")));
    }

    // the feed resumes at the page after its last complete page: that page meets the entry mark
    @Test
    void thatTheFirstPageOfAResumedFeedMeetsTheEntryMark() throws InterruptedException {
        TopicState state = lastEntry("23");
        assertEquals(Set.of("21", "22", "23"), state.committedInPage(false, page(21)));
        // the marks are used once
        assertEquals(Set.of(), state.committedInPage(false, List.of("23", "31")));
    }

    @Test
    void thatNothingIsCommittedWhenTheLastEntryIsNotInTheFirstPage() throws InterruptedException {
        TopicState state = lastEntry("23");
        assertEquals(Set.of(), state.committedInPage(false, page(24)));
        assertEquals(Set.of(), state.committedInPage(false, List.of("23", "34")));
    }

    @Test
    void thatACommittedPositionIsTakenOnce() throws InterruptedException {
        TopicState state = lastEntry("23");
        state.committedInPage(false, page(21));
        assertTrue(state.take("22"));
        assertFalse(state.take("22"));
        assertFalse(state.take("24"));
    }

    // the last record's mark holds the state of every key; the topic's last message is the last entry
    @Test
    void thatTheStateIsReadFromTheLastRecord() throws InterruptedException {
        try (ContentStore store = memory()) {
            store.bufferDocument("topic", "23", "entry", new byte[1], REQUEST);
            store.publish("topic", "23");
            TopicState empty = new TopicState();
            empty.read(store, "topic");
            PageTopic pages = new PageTopic(store, "topic", empty);
            pages.write(record("a", 1L, 2L), 1);
            pages.write(record("b", "x", null), 1);

            TopicState state = new TopicState();
            state.read(store, "topic");
            assertEquals("23", state.lastEntry());
            assertEquals(new RecordPosition(2, RecordPosition.PAGE, "b"), state.lastRecord());
            assertEquals(2, state.lastRecordNumber());
            assertEquals(2L, MarkValues.value(state.summary("a").get("next")));
            assertEquals("x", MarkValues.value(state.summary("b").get("page")));
            assertNull(state.summary("c"), "a key the state does not have");
            assertEquals(1, state.lastMark().path("streamAt").path("count").asInt());
            assertEquals(empty.lastEntryId().toString(), state.lastMark().path("streamAt").path("after").asText(),
                    "the id of the topic's last message when the run started");
            assertEquals(empty.lastEntryId(), state.lastEntryId());
        }
    }

    static PageRecord record(String key, Object page, Object next) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put("values", VALUES);
        fields.set("page", MarkValues.json(page));
        fields.set("next", MarkValues.json(next));
        return new PageRecord(RecordPosition.PAGE, key, fields, fields.deepCopy(), "page",
                "a page".getBytes(StandardCharsets.UTF_8), REQUEST);
    }

    // a page topic written by another layout of dc fails the run before anything is sent
    @Test
    void thatAPageTopicOfAnotherLayoutIsRefused() {
        try (ContentStore store = memory()) {
            store.addPaginationDocument("topic", "{\"feed\":\"loop\",\"values\":\"" + VALUES
                    + "\",\"page\":1,\"next\":2}", null, null, "page", new byte[1], REQUEST);
            ExecutionException refused = assertThrows(ExecutionException.class,
                    () -> new TopicState().read(store, "topic"));
            assertTrue(refused.getMessage().contains("give the run a new topic"), refused.getMessage());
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
            assertEquals(Set.of(), state.committedInPage(false, page(21)));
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
