package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the positions a later run writes again when its text has more than one items step, or when the values of
 * its feed change, on the engine as it is (F3 and F4 of the design of state between runs). A run reads two marks when
 * it starts: the page topic's last position, which resumes the one feed it names with the same values, and the topic's
 * last position, the entry mark. Of the items steps the run reaches that are not the resumed feed's own last page,
 * only the first skips the entries up to the entry mark, and only when the mark is in it; every later one skips
 * nothing. So an items step before the resumed feed, a feed before another, and a feed whose values are new (a job the
 * start made again) write again what an earlier run wrote, and once a list was written again, an entry the last page of
 * the feed after it gains is lost. Each test is the text of a specification (EngineCase) against
 * a source it scripts; an interrupted run is one whose store refuses the publish of a position (RefusingContentStore),
 * which writes exactly the positions before it.
 */
@ExtendWith(TestServerExtension.class)
class ListingResumePinsTest {

    static final String TOPIC = "listings";

    // a list of accounts, then a feed of transactions called after it
    static final String LIST_THEN_FEED = """
            specification LISTINGS "a list, then a feed" {
              uses api 1, jq 1
              topic "listings"

              get accounts "https://source.test/accounts" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
                call transactions()
              }

              feed transactions "https://source.test/transactions?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }
            }
            """;

    // two feeds called one after the other
    static final String TWO_FEEDS = """
            specification LISTINGS "two feeds" {
              uses api 1, jq 1
              topic "listings"

              get lists "https://source.test/lists" {
                call first()
                call second()
              }

              feed first "https://source.test/first?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }

              feed second "https://source.test/second?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }
            }
            """;

    // the shape of examples/specs/extract-job-spec.dc: the start creates a job, and a feed reads its batches
    static final String EXTRACT_JOB = """
            specification LISTINGS "an extract job" {
              uses api 1, jq 1
              topic "listings"

              get create-job "https://source.test/extracts" {
                call batches(jobId = jq '.jobId')
              }

              feed batches(jobId) "https://source.test/extracts/${jobId}/batches/${batch}" {
                start batch = 0
                items jq '.customers[]' key jq '.id' {
                  store entry
                }
                next batch = batch + 1
              }
            }
            """;

    @Inject
    TestServer testServer;

    // the source the tests script: the accounts a1 and a2; the lists answer nothing; a feed's page 0 has its items 1
    // and 2 and the next page, page 1 the items 3 and 4 and, for the transactions, page 2, whose items 5 and 6 end the
    // feed (no next), and 7 too once the source has grown; each job answers a new id, and every job has the same
    // customers, two in each of batches 0 to 2, and none in batch 3
    static final class Source {

        private final AtomicInteger jobs = new AtomicInteger();
        private volatile boolean grown;

        // the last page of the transactions gains t7
        void grow() {
            grown = true;
        }

        Answer answer(Received request) {
            String path = request.path();
            return switch (path) {
                case "/accounts" -> Answer.json("{\"items\": [{\"id\": \"a1\"}, {\"id\": \"a2\"}]}");
                case "/lists" -> Answer.json("{}");
                case "/extracts" -> Answer.json("{\"jobId\": \"job-" + jobs.incrementAndGet() + "\"}");
                case "/transactions", "/first", "/second" -> page(path, Integer.parseInt(request.query("page")));
                default -> batch(Integer.parseInt(path.substring(path.lastIndexOf('/') + 1)));
            };
        }

        private Answer page(String path, int page) {
            String prefix = path.substring(1, 2);
            boolean transactions = "/transactions".equals(path);
            int last = transactions ? 2 : 1;
            String next = page < last ? ", \"next\": " + (page + 1) : "";
            String seventh = transactions && page == last && grown ? ", {\"id\": \"t7\"}" : "";
            return Answer.json("{\"items\": [{\"id\": \"%s%d\"}, {\"id\": \"%s%d\"}%s]%s}"
                    .formatted(prefix, 2 * page + 1, prefix, 2 * page + 2, seventh, next));
        }

        private static Answer batch(int batch) {
            return batch > 2
                    ? Answer.json("{\"customers\": []}")
                    : Answer.json("{\"customers\": [{\"id\": \"c%d\"}, {\"id\": \"c%d\"}]}"
                    .formatted(2 * batch + 1, 2 * batch + 2));
        }
    }

    // the case's source scripted
    static Source scripted(EngineCase engineCase) {
        Source source = new Source();
        engineCase.source().script(source::answer);
        return source;
    }

    // a run whose store refuses the publish of a position, which fails there
    static void interrupted(EngineCase engineCase, String text, String position) throws InterruptedException {
        Ending refused = engineCase.run(text, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, position));
        assertEquals(WorkerStatus.FAILED, refused.status(), refused.causes()::toString);
    }

    static void completed(EngineCase engineCase, String text) throws InterruptedException {
        Ending ending = engineCase.run(text);
        assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
    }

    // F3: the resumed run creates a second job, whose id makes the feed another feed, so it starts at batch 0; its
    // batch 0 is the run's first items step, and the entry mark, c3, is in batch 1, so nothing is skipped: c1, c2 and
    // c3 are written again
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatAResumedExtractJobWithANewJobWritesTheEarlierBatchesAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            interrupted(engineCase, EXTRACT_JOB, "c4");
            assertEquals(List.of("c1", "c2", "c3"), engineCase.positions(TOPIC));

            completed(engineCase, EXTRACT_JOB);

            assertEquals(List.of("c1", "c2", "c3", "c1", "c2", "c3", "c4", "c5", "c6"), engineCase.positions(TOPIC));
            assertTrue(engineCase.source().lines().contains("GET /extracts/job-2/batches/0"), "job 2 starts at batch 0");
        }
    }

    // F4a: the run stopped in the feed, at the start of its page 1; the list before it is the first items step of the
    // resumed run, the entry mark (t2) is not in it, so a1 and a2 are written again. The feed resumes at page 1
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatAListBeforeAResumedFeedIsWrittenAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            interrupted(engineCase, LIST_THEN_FEED, "t3");
            assertEquals(List.of("a1", "a2", "t1", "t2"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "a1", "a2", "t3", "t4", "t5", "t6"),
                    engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }

    // F4b: the run stopped in the feed's page 1 after t3; the list took the one skip of the resumed run, so the feed's
    // page 1, where the entry mark is, skips nothing and t3 is written again, besides a1 and a2 (F4a)
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheResumedPageOfAFeedAfterAListWritesItsWrittenEntriesAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            interrupted(engineCase, LIST_THEN_FEED, "t4");
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "a1", "a2", "t3", "t4", "t5", "t6"),
                    engineCase.positions(TOPIC));
        }
    }

    // F4c, with no fault: after a run that ended, the next run asks the feed's last page again and skips its entries,
    // but the list before the feed is the first items step and the entry mark (t6) is not in it, so a1 and a2 are
    // written again. That moves the entry mark to a2: the run after it takes a1 and a2 as written, and the feed's last
    // page, where a2 is not, as written whole, so t7, which that page has gained, is never written
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheRunAfterAnEndedFeedWritesTheListBeforeItAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Source source = scripted(engineCase);
            completed(engineCase, LIST_THEN_FEED);
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6", "a1", "a2"),
                    engineCase.positions(TOPIC));
            assertEquals(List.of("GET /accounts", "GET /transactions?page=2"),
                    engineCase.source().lines().subList(4, 6));

            source.grow();
            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6", "a1", "a2"),
                    engineCase.positions(TOPIC));
            assertEquals(List.of("GET /accounts", "GET /transactions?page=2"),
                    engineCase.source().lines().subList(6, 8));
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }

    // F4d: the run stopped in the second of two feeds, after s3; the page topic's last mark is the second's, so the
    // first starts at its start and writes f1 to f4, and keeps their pages, again; its page 0 took the one skip, so the
    // second's resumed page skips nothing and s3 is written again (F4b)
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheFirstOfTwoFeedsIsWrittenAgainWhenTheSecondResumes() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            interrupted(engineCase, TWO_FEEDS, "s4");
            assertEquals(List.of("f1", "f2", "f3", "f4", "s1", "s2", "s3"), engineCase.positions(TOPIC));

            completed(engineCase, TWO_FEEDS);

            assertEquals(List.of("f1", "f2", "f3", "f4", "s1", "s2", "s3", "f1", "f2", "f3", "f4", "s3", "s4"),
                    engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "0", "0", "1", "1"), engineCase.pages(TOPIC));
        }
    }
}
