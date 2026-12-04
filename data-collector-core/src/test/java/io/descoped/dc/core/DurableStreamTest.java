package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A stream is durable: a worker that is stopped and resumed, however it resumes, writes every entry once, in order,
 * and every complete page once; a page is committed only when it is complete (#71, #72). Where the stops land does
 * not matter: the result must be the same.
 *
 * Each test is the text of a specification (EngineCase) against a feed the test scripts: from any position below its
 * end it gives a whole page, the entries from that position on with a link to the next page, and from its end on an
 * empty page. A page is kept at its cursor, the position of its first entry.
 */
@ExtendWith(TestServerExtension.class)
class DurableStreamTest {

    static final int ENTRIES = 3000;
    static final String TOPIC = "durable";
    static final String PAGES = TOPIC + "-pages";
    static final String RESUME_AFTER_THE_LAST_ENTRY = "${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}";
    static final String RESUME_AT_THE_NEXT_PAGE = "${cast.toLong(contentStream.lastOrInitialPagePosition(-9)) + 10}";
    static final String RESUME_AT_THE_LAST_PAGE = "${cast.toLong(contentStream.lastOrInitialPagePosition(1))}";
    static final String EVERY_ENTRY_ONCE = "every entry once, in order: ";
    static final String THE_STREAM_REACHES_ITS_END = "the stream reaches its end: ";
    static final String POSITIONS_LEFT_BUFFERED = "positions left buffered";

    // the feed, read ahead 15 positions, its pages kept and each entry stored. The four blanks, in order: an entry
    // limit, the first position (a resume mark), more steps of an entry, and more functions
    static final String SPECIFICATION = """
            specification durable "pages" {
              topic "durable"
              %s
              header accept = "application/xml"
              var nextPosition = %s

              paginate loop {
                cursor fromPosition = nextPosition
                until nextPosition is null
                read-ahead 15
                keep-pages
                call page()
              }

              get page "https://source.test/events?position=${fromPosition}" {
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                  %s
                }
                next nextPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
              }
              %s
            }
            """;

    // the stops of stopAndResume: each run is stopped once the stream holds this many entries and its first page is
    // kept. A run stopped before that and resumed after its last entry starts its pages where it resumed, so the
    // first page would not be 1
    static final long[] STOPS = {1, 1000, 2000};

    @Inject
    TestServer testServer;

    static String specification(String resume) {
        return SPECIFICATION.formatted("", resume, "", "");
    }

    // the specification with an entry limit
    static String specification(String resume, int limit) {
        return SPECIFICATION.formatted("limit " + limit + " entries", resume, "", "");
    }

    // what the feed answers: its page size and its end, the first position it has no entry for
    record Feed(int pageSize, int end) {
    }

    // a page of the feed, for a request that accepts XML; 406 for one that does not, 404 for anything else
    static Answer answer(Received request, Feed feed) {
        if (!"/events".equals(request.path())) {
            return Answer.text(404, "Not found");
        }
        if (!"application/xml".equals(request.header("accept"))) {
            return Answer.text(406, "XML only");
        }
        long position = Long.parseLong(request.query("position"));
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><feed>");
        if (position < feed.end()) {
            xml.append("<link rel=\"next\" href=\"https://source.test/events?position=").append(position + feed.pageSize()).append("\"/>");
            for (long entry = position; entry < position + feed.pageSize(); entry++) {
                xml.append("<entry><id>").append(entry).append("</id></entry>");
            }
        }
        return Answer.xml(xml.append("</feed>").toString());
    }

    static EngineCase feed(EngineCase engineCase, Feed feed) {
        engineCase.source().script(request -> answer(request, feed));
        return engineCase;
    }

    static long last(EngineCase engineCase) {
        String last = engineCase.store().lastPosition(TOPIC);
        return last == null ? 0 : Long.parseLong(last);
    }

    static List<Long> numbers(List<String> positions) {
        return positions.stream().map(Long::valueOf).toList();
    }

    // three runs, each stopped once the stream holds STOPS[n] entries and a page, and at least one entry of the run's
    // own (a stopped run can write past the next stop before it ends), then a run to the end
    List<Long> stopAndResume(String resume) throws Exception {
        try (EngineCase engineCase = feed(EngineCase.of(testServer), new Feed(10, ENTRIES))) {
            for (long stop : STOPS) {
                long reached = Math.max(stop, last(engineCase) + 1);
                EngineCase.Run run = engineCase.start(specification(resume));
                EngineCase.await(() -> last(engineCase) >= reached && engineCase.store().lastPosition(PAGES) != null,
                        "the stream holds " + reached + " entries and a page");
                run.stop();
                assertEquals(Status.CANCELED, run.awaitEnd().status(), "the run is stopped");
                // what the stopped run buffered and did not publish is gone (#72)
                assertEquals(0, engineCase.store().monitor().build().activePositionCount, POSITIONS_LEFT_BUFFERED);
            }
            assertEquals(Status.COMPLETED, engineCase.run(specification(resume)).status());

            // the feed gives a whole page of 10 from any position below its end and nothing from there on, and a
            // resumed run's pages start wherever it resumed. So the last page starts somewhere in ENTRIES - 10 ..
            // ENTRIES - 1, and the stream ends between ENTRIES - 1 (a run resumed on a multiple of 10) and ENTRIES + 8
            List<Long> entries = numbers(engineCase.positions(TOPIC));
            long last = entries.isEmpty() ? 0 : entries.getLast();
            assertTrue(last >= ENTRIES - 1, () -> THE_STREAM_REACHES_ITS_END + difference(entries));

            List<Long> pages = numbers(engineCase.positions(PAGES));
            assertInOrder(pages);
            // the stream ends with its last complete page, so a page that lost its last entry cannot hide behind the bound
            assertEquals(pages.getLast() + 9, last, () -> "the stream ends with its last complete page: " + difference(entries));
            assertEquals(1L, pages.getFirst());
            assertTrue(pages.getLast() <= last, () -> "no empty page: " + pages.getLast() + " after the last entry " + last);
            return entries;
        }
    }

    // each position from 1 to the last of the entries, once, in order
    static List<Long> onceEach(List<Long> entries) {
        return LongStream.rangeClosed(1, entries.isEmpty() ? 0 : entries.getLast()).boxed().toList();
    }

    static void assertInOrder(List<Long> pages) {
        for (int i = 1; i < pages.size(); i++) {
            long previous = pages.get(i - 1);
            long page = pages.get(i);
            assertTrue(page > previous, () -> "every complete page once, in order: " + previous + " then " + page);
        }
    }

    static String difference(List<Long> positions) {
        TreeMap<Long, Integer> counts = new TreeMap<>();
        positions.forEach(position -> counts.merge(position, 1, Integer::sum));
        long last = positions.isEmpty() ? 0 : positions.getLast();
        List<Long> missing = LongStream.rangeClosed(1, last).filter(position -> !counts.containsKey(position)).boxed().toList();
        List<Long> twice = counts.entrySet().stream().filter(entry -> entry.getValue() > 1).map(Map.Entry::getKey).toList();
        List<String> backwards = new ArrayList<>();
        for (int i = 1; i < positions.size(); i++) {
            if (positions.get(i) < positions.get(i - 1)) {
                backwards.add(positions.get(i - 1) + "->" + positions.get(i));
            }
        }
        return "messages " + positions.size() + ", missing " + missing + ", twice " + twice + ", backwards " + backwards;
    }

    // a run the entry limit stops is a stop like any other: the page it cut is not complete, so it is not committed,
    // and the next run writes the rest of it. The limit counts pages and entries, so 26 cuts the third page of ten
    // after four entries, and 22 cuts a page before its first entry. Each cut run completes before the feed's end.
    List<Long> cutByTheEntryLimitAndResume(String resume) throws Exception {
        int end = 100;
        try (EngineCase engineCase = feed(EngineCase.of(testServer), new Feed(10, end))) {
            for (int limit : new int[]{26, 22}) {
                assertEquals(Status.COMPLETED, engineCase.run(specification(resume, limit)).status());
                assertTrue(last(engineCase) < end, "the limit cuts the run before the feed's end");
            }
            assertEquals(Status.COMPLETED, engineCase.run(specification(resume)).status());

            List<Long> entries = numbers(engineCase.positions(TOPIC));
            long last = entries.isEmpty() ? 0 : entries.getLast();
            assertTrue(last >= end, () -> THE_STREAM_REACHES_ITS_END + difference(entries));
            assertInOrder(numbers(engineCase.positions(PAGES)));
            return entries;
        }
    }

    @Test
    @Timeout(120)
    void thatARunCutByTheEntryLimitResumesAfterTheLastEntry() throws Exception {
        List<Long> entries = cutByTheEntryLimitAndResume(RESUME_AFTER_THE_LAST_ENTRY);
        assertEquals(onceEach(entries), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
    }

    @Test
    @Timeout(120)
    void thatARunCutByTheEntryLimitResumesAtTheNextPage() throws Exception {
        List<Long> entries = cutByTheEntryLimitAndResume(RESUME_AT_THE_NEXT_PAGE);
        assertEquals(onceEach(entries), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
    }

    @Test
    @Timeout(120)
    void thatARunCutByTheEntryLimitResumesAtTheLastPage() throws Exception {
        List<Long> entries = cutByTheEntryLimitAndResume(RESUME_AT_THE_LAST_PAGE);
        assertEquals(onceEach(entries), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
    }

    // the case stopAndResume allows for: a run on a multiple of 10 ends at ENTRIES - 1, as its next page is empty
    @Test
    @Timeout(120)
    void thatARunFromAMultipleOfTenEndsOneBeforeTheFeedsEnd() throws Exception {
        try (EngineCase engineCase = feed(EngineCase.of(testServer), new Feed(10, ENTRIES))) {
            assertEquals(Status.COMPLETED, engineCase.run(specification("\"" + (ENTRIES - 10) + "\"")).status());
            assertEquals(LongStream.rangeClosed(ENTRIES - 10, ENTRIES - 1).boxed().toList(), numbers(engineCase.positions(TOPIC)));
        }
    }

    @Test
    @Timeout(120)
    void thatAResumeAfterTheLastEntryIsDurable() throws Exception {
        List<Long> entries = stopAndResume(RESUME_AFTER_THE_LAST_ENTRY);
        assertEquals(onceEach(entries), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
    }

    @Test
    @Timeout(120)
    void thatAResumeAtTheNextPageIsDurable() throws Exception {
        List<Long> entries = stopAndResume(RESUME_AT_THE_NEXT_PAGE);
        assertEquals(onceEach(entries), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
    }

    @Test
    @Timeout(120)
    void thatAResumeAtTheLastPageIsDurable() throws Exception {
        List<Long> entries = stopAndResume(RESUME_AT_THE_LAST_PAGE);
        assertEquals(onceEach(entries), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
    }

    // the feed's last page grows between runs, and the specification resumes on it: the entries it gained are
    // written, the ones the earlier run committed are not (a page at position 21 holds 21-30, then 21-40)
    @Test
    @Timeout(120)
    void thatAGrownLastPageKeepsItsNewEntries() throws Exception {
        AtomicReference<Feed> feed = new AtomicReference<>(new Feed(10, 25));
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> answer(request, feed.get()));
            assertEquals(Status.COMPLETED, engineCase.run(specification(RESUME_AT_THE_LAST_PAGE)).status());
            feed.set(new Feed(20, 45));
            assertEquals(Status.COMPLETED, engineCase.run(specification(RESUME_AT_THE_LAST_PAGE)).status());

            List<Long> entries = numbers(engineCase.positions(TOPIC));
            assertEquals(LongStream.rangeClosed(1, 60).boxed().toList(), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
            assertEquals(List.of(1L, 11L, 21L, 41L), numbers(engineCase.positions(PAGES)));
        }
    }

    // each entry stores its content, then asks for a document the feed does not have, which fails it
    @Test
    @Timeout(120)
    void thatAFailedPageIsNotCommitted() throws Exception {
        try (EngineCase engineCase = feed(EngineCase.of(testServer), new Feed(10, ENTRIES))) {
            String failingEntries = SPECIFICATION.formatted("", "\"1\"", "call entry()", """
                    get entry "https://source.test/does-not-exist" {
                        accept 200..299
                      }""");
            assertEquals(Status.FAILED, engineCase.run(failingEntries).status());
            assertEquals(List.of(), engineCase.positions(PAGES));
            assertEquals(List.of(), engineCase.positions(TOPIC));
            // the failed run's buffered content is gone, so a later run never publishes it (#72)
            assertEquals(0, engineCase.store().monitor().build().activePositionCount, POSITIONS_LEFT_BUFFERED);
        }
    }

    // the store fails at position 25, as rawdata-client does when its store is unreachable or a publish is over its
    // limits: the run writes exactly 1-24 and nothing after, so a run resumed after its last entry writes 25 and every
    // entry once (before #78, it went on with 26, and the resumed run started at 27)
    @Test
    @Timeout(120)
    void thatNothingIsPublishedAfterARefusedPublish() throws Exception {
        try (EngineCase engineCase = feed(EngineCase.of(testServer), new Feed(10, 60))) {
            String specification = specification(RESUME_AFTER_THE_LAST_ENTRY);
            assertEquals(Status.FAILED,
                    engineCase.run(specification, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, "25")).status());
            // the topic is read once, below, so here only its last position: the rest of the test shows 1-24 are there once
            assertEquals("24", engineCase.store().lastPosition(TOPIC), "exactly the positions before the refused one");

            assertEquals(Status.COMPLETED, engineCase.run(specification).status());
            // the feed gives a whole page from any position before its end, so the resumed run ends a few entries
            // after 60
            List<Long> entries = numbers(engineCase.positions(TOPIC));
            long last = entries.isEmpty() ? 0 : entries.getLast();
            assertTrue(last >= 60, () -> THE_STREAM_REACHES_ITS_END + difference(entries));
            assertEquals(LongStream.rangeClosed(1, last).boxed().toList(), entries, () -> EVERY_ENTRY_ONCE + difference(entries));
        }
    }
}
