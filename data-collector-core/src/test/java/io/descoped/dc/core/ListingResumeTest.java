package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A later run of a text with more than one items step, or whose feed gets new values, writes each position once (F3
 * and F4 of the design of state between runs, closed). Every items step a run reaches is a listing with a key of its
 * own, made from its call path, and resumes by its own records: a list that ended lists again and skips its entries up
 * to its last one, a feed that ended reads its last page again and skips what that page released, the listing the run
 * stopped in goes on and its open page skips what the topic holds after the listing's last record, and a pass with
 * new values (a job the start made again) replaces the one it did not end and skips what that one wrote. Each test is
 * the text of a specification (EngineCase) against a source it scripts; an interrupted run is one whose store refuses
 * the publish of a position (RefusingContentStore), which writes exactly the positions before it.
 */
class ListingResumeTest {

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

    // a request function that creates a job, and a feed that reads its batches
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

    // the source the tests script: the accounts a1 and a2; the lists answer nothing; a feed's page 0 has its items 1
    // and 2 and the next page, page 1 the items 3 and 4 and, for the transactions, page 2, whose items 5 and 6 end the
    // feed (no next), and 7 too once the source has grown; each job answers a new id, and every job has the same
    // customers, two in each of batches 0 to 2, and none in batch 3
    static final class Source {

        private final AtomicInteger jobs = new AtomicInteger();
        private volatile boolean grown;
        private volatile boolean moreAccounts;

        // the accounts gain a3
        void moreAccounts() {
            moreAccounts = true;
        }

        // the last page of the transactions gains t7
        void grow() {
            grown = true;
        }

        Answer answer(Received request) {
            String path = request.path();
            return switch (path) {
                case "/accounts" -> Answer.json("{\"items\": [{\"id\": \"a1\"}, {\"id\": \"a2\"}"
                        + (moreAccounts ? ", {\"id\": \"a3\"}" : "") + "]}");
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
        assertEquals(RunStatus.FAILED, refused.status(), refused.causes()::toString);
    }

    static void completed(EngineCase engineCase, String text) throws InterruptedException {
        Ending ending = engineCase.run(text);
        assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
    }

    // F3: the resumed run creates a second job, whose id gives the feed new values: its pass replaces the one the
    // interrupted run did not end, so it starts at batch 0 and skips c1, c2 and c3, which that pass wrote
    @Test
    @Timeout(60)
    void thatAResumedExtractJobWithANewJobWritesEachCustomerOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            interrupted(engineCase, EXTRACT_JOB, "c4");
            assertEquals(List.of("c1", "c2", "c3"), engineCase.positions(TOPIC));

            completed(engineCase, EXTRACT_JOB);

            assertEquals(List.of("c1", "c2", "c3", "c4", "c5", "c6"), engineCase.positions(TOPIC));
            assertTrue(engineCase.source().lines().contains("GET /extracts/job-2/batches/0"), "job 2 starts at batch 0");
            assertEquals(List.of("0", "0", "1", "2"), engineCase.pages(TOPIC),
                    "batch 0 of job 1, then batches 0 to 2 of job 2, whose batch 0 has no entry it wrote");
        }
    }

    // two runs stopped in a row, each creating a new job: the third job's pass replaces the second's, which replaced the
    // first's, and skips what both wrote, c1 and c2 of the first run and c3 and c4 of the second
    @Test
    @Timeout(60)
    void thatAJobReplacedTwiceWritesEachCustomerOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            interrupted(engineCase, EXTRACT_JOB, "c3");
            interrupted(engineCase, EXTRACT_JOB, "c5");
            assertEquals(List.of("c1", "c2", "c3", "c4"), engineCase.positions(TOPIC));

            completed(engineCase, EXTRACT_JOB);

            assertEquals(List.of("c1", "c2", "c3", "c4", "c5", "c6"), engineCase.positions(TOPIC));
        }
    }

    // a pass the source gives again with new values after the pass before ended is a new pass, which writes its
    // positions again: that is the rule, as a key with a version makes it the normal case
    @Test
    @Timeout(60)
    void thatANewJobAfterAnEndedOneWritesItsCustomersAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            completed(engineCase, EXTRACT_JOB);
            completed(engineCase, EXTRACT_JOB);

            assertEquals(List.of("c1", "c2", "c3", "c4", "c5", "c6", "c1", "c2", "c3", "c4", "c5", "c6"),
                    engineCase.positions(TOPIC));
        }
    }

    // the run stopped in the list, after a1: the list goes on, and its open page skips a1
    @Test
    @Timeout(60)
    void thatAListTheRunStoppedInGoesOn() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            interrupted(engineCase, LIST_THEN_FEED, "a2");
            assertEquals(List.of("a1"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6"), engineCase.positions(TOPIC));
        }
    }

    // F4a: the run stopped in the feed, at the start of its page 1; the list before it ended, so it lists again and
    // skips a1 and a2, and the feed resumes at page 1
    @Test
    @Timeout(60)
    void thatAListBeforeAResumedFeedIsNotWrittenAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            interrupted(engineCase, LIST_THEN_FEED, "t3");
            assertEquals(List.of("a1", "a2", "t1", "t2"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }

    // F4b: the run stopped in the feed's page 1 after t3; the page is the open page, whose entries up to t3 the
    // resumed run skips, though the list wrote records after the feed's last page
    @Test
    @Timeout(60)
    void thatTheResumedPageOfAFeedAfterAListSkipsItsWrittenEntries() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            interrupted(engineCase, LIST_THEN_FEED, "t4");
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6"), engineCase.positions(TOPIC));
        }
    }

    // F4b over two runs: the second run is stopped in the list it lists again, before the feed; the third still
    // skips t3, as the open entry stays with the feed's key until the feed writes a record
    @Test
    @Timeout(60)
    void thatTheOpenPageOutlivesARunThatStoppedBeforeIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            interrupted(engineCase, LIST_THEN_FEED, "t4");
            source.moreAccounts();
            interrupted(engineCase, LIST_THEN_FEED, "t4");
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "a3"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "a3", "t4", "t5", "t6"), engineCase.positions(TOPIC));
        }
    }

    // F4c, with no fault: after a run that ended, the next run lists the accounts again and skips them, and reads the
    // feed's last page again and skips what it released; once that page gains t7, the run after writes t7 alone
    @Test
    @Timeout(60)
    void thatTheRunAfterAnEndedFeedWritesOnlyWhatTheSourceGained() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase, LIST_THEN_FEED);
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /accounts", "GET /transactions?page=2"),
                    engineCase.source().lines().subList(4, 6));

            source.grow();
            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5", "t6", "t7"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /accounts", "GET /transactions?page=2"),
                    engineCase.source().lines().subList(6, 8));
            assertEquals(List.of("0", "1", "2", "2", "2"), engineCase.pages(TOPIC),
                    "the last page, kept each time it is read again: without its body when nothing of it was new");
        }
    }

    // F4d: the run stopped in the second of two feeds, after s3; each feed resumes by its own key: the first ended, so
    // it reads its last page again and finds it written, and the second resumes at its page 1, which meets the entry
    // mark, so s3 is not written again and s4 is
    @Test
    @Timeout(60)
    void thatEachOfTwoFeedsResumesByItsOwnRecords() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            interrupted(engineCase, TWO_FEEDS, "s4");
            assertEquals(List.of("f1", "f2", "f3", "f4", "s1", "s2", "s3"), engineCase.positions(TOPIC));

            completed(engineCase, TWO_FEEDS);

            assertEquals(List.of("f1", "f2", "f3", "f4", "s1", "s2", "s3", "s4"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "0", "1", "1"), engineCase.pages(TOPIC));
        }
    }

    // a feed whose page calls a list of the page's details after its items
    static final String FEED_CALLS_LIST = """
            specification LISTINGS "a feed that calls a list" {
              uses api 1, jq 1
              topic "listings"

              feed pages "https://source.test/pages?page=${page}" {
                start page = 1
                items jq '.items[]' key jq '.id' {
                  store item
                }
                call details(p = jq '.page')
                next page = jq '.next'
              }

              get details(p) "https://source.test/details/${p}" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    // two lists whose items have the same keys; the second's items each fetch their detail
    static final String TWO_LISTS = """
            specification LISTINGS "two lists" {
              uses api 1, jq 1
              topic "listings"

              get lists "https://source.test/lists" {
                call first()
                call second()
              }

              get first "https://source.test/first" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }

              get second "https://source.test/second" {
                items jq '.items[]' key jq '.id' {
                  call detail(id = jq '.id')
                }
              }

              get detail(id) "https://source.test/detail/${id}" {
                store response
              }
            }
            """;

    // a second stop in the same open page of the feed, after a run that listed the accounts again: the third run
    // skips t3 and t4, which the two runs before it wrote, and writes t5 once
    @Test
    @Timeout(60)
    void thatASecondStopInTheOpenPageOfAFeedAfterAListWritesEachEntryOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/accounts" -> Answer.json("{\"items\": [{\"id\": \"a1\"}, {\"id\": \"a2\"}]}");
                default -> "0".equals(request.query("page"))
                        ? Answer.json("{\"items\": [{\"id\": \"t1\"}, {\"id\": \"t2\"}], \"next\": 1}")
                        : Answer.json("{\"items\": [{\"id\": \"t3\"}, {\"id\": \"t4\"}, {\"id\": \"t5\"}]}");
            });
            interrupted(engineCase, LIST_THEN_FEED, "t4");
            interrupted(engineCase, LIST_THEN_FEED, "t5");
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "t5"), engineCase.positions(TOPIC));
        }
    }

    // the run stopped in the list a page of the feed calls, after the page's own entries: the feed resumes at that
    // page and skips f3 and f4, which the topic holds after the feed's last record, though the list's pass is the
    // page topic's last record
    @Test
    @Timeout(60)
    void thatAFeedResumedAfterTheListItsPageCallsSkipsThePageItWrote() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> {
                if (request.path().startsWith("/details/")) {
                    return Answer.json("{\"items\": [{\"id\": \"d" + request.path().substring("/details/".length())
                            + "\"}]}");
                }
                return "1".equals(request.query("page"))
                        ? Answer.json("{\"page\": 1, \"items\": [{\"id\": \"f1\"}, {\"id\": \"f2\"}], \"next\": 2}")
                        : Answer.json("{\"page\": 2, \"items\": [{\"id\": \"f3\"}, {\"id\": \"f4\"}]}");
            });
            interrupted(engineCase, FEED_CALLS_LIST, "d2");
            assertEquals(List.of("f1", "f2", "d1", "f3", "f4"), engineCase.positions(TOPIC));

            completed(engineCase, FEED_CALLS_LIST);

            assertEquals(List.of("f1", "f2", "d1", "f3", "f4", "d2"), engineCase.positions(TOPIC));
        }
    }

    // the second list's first item fails after the first list wrote 1 and 2: the second list goes on in its pass, and
    // as it wrote no entry, it writes 1, 2 and 3, though the topic's last entry is the first list's 2
    @Test
    @Timeout(60)
    void thatAListResumedBeforeItsFirstEntryWritesWhatAnotherListWrote() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            AtomicBoolean failing = new AtomicBoolean(true);
            twoLists(engineCase, failing);
            Ending failed = engineCase.run(TWO_LISTS);
            assertEquals(RunStatus.FAILED, failed.status(), failed.causes()::toString);
            assertEquals(List.of("1", "2"), engineCase.positions(TOPIC));

            failing.set(false);
            completed(engineCase, TWO_LISTS);

            assertEquals(List.of("1", "2", "1", "2", "3"), engineCase.positions(TOPIC));
        }
    }

    // as above, with the task's limit ending the run at the first list's last entry
    @Test
    @Timeout(60)
    void thatAListResumedAfterTheLimitWritesWhatAnotherListWrote() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            twoLists(engineCase, new AtomicBoolean());
            engineCase.limit(2);
            Ending limited = engineCase.run(TWO_LISTS);
            assertEquals(List.of("1", "2"), engineCase.positions(TOPIC), limited.causes()::toString);

            engineCase.noLimit();
            completed(engineCase, TWO_LISTS);

            assertEquals(List.of("1", "2", "1", "2", "3"), engineCase.positions(TOPIC));
        }
    }

    // the open page skips each position the topic holds after the feed's last record, those of other listings too:
    // the accounts gain t4 in a run stopped at a3, after the feed's open page wrote t3, so the feed that goes on skips
    // its own t4 as written, and only the accounts' t4 is in the topic
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheOpenPageSkipsAPositionAnotherListingWroteAfterIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            AtomicBoolean grown = new AtomicBoolean();
            engineCase.source().script(request -> switch (request.path()) {
                case "/accounts" -> Answer.json("{\"items\": [{\"id\": \"a1\"}, {\"id\": \"a2\"}"
                        + (grown.get() ? ", {\"id\": \"t4\"}, {\"id\": \"a3\"}" : "") + "]}");
                default -> "0".equals(request.query("page"))
                        ? Answer.json("{\"items\": [{\"id\": \"t1\"}, {\"id\": \"t2\"}], \"next\": 1}")
                        : Answer.json("{\"items\": [{\"id\": \"t3\"}, {\"id\": \"t4\"}]}");
            });
            interrupted(engineCase, LIST_THEN_FEED, "t4");
            grown.set(true);
            interrupted(engineCase, LIST_THEN_FEED, "a3");
            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4"), engineCase.positions(TOPIC));

            completed(engineCase, LIST_THEN_FEED);

            assertEquals(List.of("a1", "a2", "t1", "t2", "t3", "t4", "a3"), engineCase.positions(TOPIC));
        }
    }

    // the source of TWO_LISTS: the first list 1 and 2, the second 1, 2 and 3; the detail of 1 answers 500, each
    // try of it, while it is failing
    private static void twoLists(EngineCase engineCase, AtomicBoolean failing) {
        engineCase.source().script(request -> switch (request.path()) {
            case "/lists" -> Answer.json("{}");
            case "/first" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}");
            case "/second" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}, {\"id\": \"3\"}]}");
            case "/detail/1" -> failing.get()
                    ? Answer.json(500, "{}") : Answer.json("{\"id\": \"1\"}");
            default -> Answer.json("{\"id\": \"" + request.path().substring("/detail/".length()) + "\"}");
        });
    }

    // the records of a list then a feed, in the stream's order: the list's pass and end around its entries, then the
    // feed's pass, a page record after each page and its end
    @Test
    @Timeout(60)
    void thatEachListingWritesItsPassAndItsEnd() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            completed(engineCase, LIST_THEN_FEED);

            List<String> kinds = PageRecords.of(engineCase.store(), TOPIC).stream()
                    .map(written -> written.position().kind() + " " + written.mark().path("function").asText())
                    .toList();
            assertEquals(List.of("pass accounts", "end accounts", "pass transactions", "page transactions",
                    "page transactions", "page transactions", "end transactions"), kinds);
        }
    }
}
