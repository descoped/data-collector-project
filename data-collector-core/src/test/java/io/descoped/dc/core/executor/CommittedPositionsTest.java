package io.descoped.dc.core.executor;

import io.descoped.dc.api.CorrelationIds;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.http.Headers;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The marks a worker reads when it starts: where a feed resumes (the page mark, the last position of the page topic)
 * and which positions of the pages it then reads are committed (the last position of the topic).
 */
class CommittedPositionsTest {

    static final String VALUES = PageMark.hash(Map.of());

    static List<String> page(int first) {
        return IntStream.range(first, first + 10).mapToObj(String::valueOf).toList();
    }

    // the feed ended at the page 2 (entries 11-20); the last entry is 13: the page has grown since, so what follows 13
    // is new
    @Test
    void thatAPageTheFeedEndedAtIsCommittedUpToTheLastEntry() {
        CommittedPositions committedPositions = new CommittedPositions(new PageMark("loop", VALUES, 2L, null), "13");
        assertEquals(Set.of("11", "12", "13"), committedPositions.committedInPage(true, page(11)));
        // the mark is used: a later page is not affected
        assertEquals(Set.of(), committedPositions.committedInPage(false, List.of("13", "21")));
    }

    // a page the feed ended at whose entries the topic has all, its last entry later: every entry is committed
    @Test
    void thatAPageWhoseLastEntryIsLaterIsCommittedWhole() {
        CommittedPositions committedPositions = new CommittedPositions(new PageMark("loop", VALUES, 2L, null), "23");
        assertEquals(Set.copyOf(page(11)), committedPositions.committedInPage(true, page(11)));
        assertEquals(Set.of("21", "22", "23"), committedPositions.committedInPage(false, page(21)));
        assertEquals(Set.of(), committedPositions.committedInPage(false, List.of("23", "31")));
    }

    // the feed resumes at the page after its last complete page: that page meets the entry mark
    @Test
    void thatTheFirstPageOfAResumedFeedMeetsTheEntryMark() {
        CommittedPositions committedPositions = new CommittedPositions(new PageMark("loop", VALUES, 1L, 2L), "23");
        assertEquals(Set.of("21", "22", "23"), committedPositions.committedInPage(false, page(21)));
        // the marks are used once
        assertEquals(Set.of(), committedPositions.committedInPage(false, List.of("23", "31")));
    }

    @Test
    void thatNothingIsCommittedWhenTheLastEntryIsNotInTheFirstPage() {
        CommittedPositions committedPositions = new CommittedPositions(new PageMark("loop", VALUES, 1L, 2L), "23");
        assertEquals(Set.of(), committedPositions.committedInPage(false, page(24)));
        assertEquals(Set.of(), committedPositions.committedInPage(false, List.of("23", "34")));
    }

    @Test
    void thatACommittedPositionIsTakenOnce() {
        CommittedPositions committedPositions = new CommittedPositions(new PageMark("loop", VALUES, 1L, 2L), "23");
        committedPositions.committedInPage(false, page(21));
        assertTrue(committedPositions.take("22"));
        assertFalse(committedPositions.take("22"));
        assertFalse(committedPositions.take("24"));
    }

    // a feed resumes from the mark only when it is its own: the same feed with the same values
    @Test
    void thatTheMarksAreReadFromTheTopicAndItsPageTopic() {
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", Map.of());
        HttpRequestInfo request = new HttpRequestInfo(CorrelationIds.create(), null, -1, new Headers(), new Headers(), -1);
        contentStore.bufferDocument("topic", "23", "entry", new byte[1], request);
        contentStore.publish("topic", "23");
        PageMark mark = new PageMark("loop", VALUES, 1L, 2L);
        contentStore.addPaginationDocument("topic", mark.position(), "page", new byte[1], request);
        CommittedPositions committedPositions = new CommittedPositions();
        committedPositions.read(contentStore, "topic");
        assertEquals(mark, committedPositions.resume("loop", VALUES));
        assertNull(committedPositions.resume("other", VALUES), "another feed starts from its start");
        assertNull(committedPositions.resume("loop", PageMark.hash(Map.of("folder", "2"))),
                "the same feed for other values starts from its start");
        assertEquals(Set.of("21", "22", "23"), committedPositions.committedInPage(false, page(21)));
    }

    @Test
    void thatAnEmptyStoreCommitsNothing() {
        CommittedPositions committedPositions = new CommittedPositions();
        committedPositions.read(ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", Map.of()), "topic");
        assertNull(committedPositions.resume("loop", VALUES));
        assertEquals(Set.of(), committedPositions.committedInPage(false, page(1)));
    }

    // a mark is a JSON object whose paging values keep their types, and reads back as itself
    @Test
    void thatAMarkReadsBackWithItsTypes() {
        PageMark numbers = new PageMark("loop", VALUES, 1L, 2L);
        assertEquals("{\"feed\":\"loop\",\"values\":\"" + VALUES + "\",\"page\":1,\"next\":2}", numbers.position());
        for (PageMark mark : List.of(numbers, new PageMark("loop", VALUES, "a", null),
                new PageMark("loop", VALUES, new BigDecimal("1.5"), true))) {
            assertEquals(mark, PageMark.parse(mark.position()), mark.position());
        }
        assertEquals(2L, numbers.resume());
        assertFalse(numbers.resumesAtItsPage());
        PageMark ended = new PageMark("loop", VALUES, "a", null);
        assertEquals("a", ended.resume());
        assertTrue(ended.resumesAtItsPage());
    }

    // a position of the page topic that is no mark resumes nothing: an earlier layout, a number, broken JSON
    @Test
    void thatAPositionThatIsNoMarkIsNone() {
        for (String position : List.of("11", "{", "{\"feed\":1}", "{\"feed\":\"f\",\"values\":\"v\",\"page\":null,"
                + "\"next\":null}", "{\"feed\":\"f\",\"values\":\"v\",\"page\":{},\"next\":null}")) {
            assertNull(PageMark.parse(position), position);
        }
        assertNull(PageMark.parse(null));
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
        assertEquals(PageMark.hash(ab), PageMark.hash(ba));
        assertEquals(16, PageMark.hash(ab).length());
        Map<String, String> nothing = new LinkedHashMap<>();
        nothing.put("a", null);
        assertNotEquals(PageMark.hash(Map.of("a", "")), PageMark.hash(nothing));
        assertEquals("e3b0c44298fc1c14", PageMark.hash(Map.of()), "the hash of no value");
    }
}
