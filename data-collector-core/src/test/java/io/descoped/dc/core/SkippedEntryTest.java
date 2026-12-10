package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * An entry a run skips as an earlier run's makes no request: its detail is not asked again, whether a resume skips it
 * (the open page up to the topic's last entry, the last page of a feed that ended), or the overlap of a carried time.
 * An entry whose steps reach a listing of their own still runs, so that listing resumes by its own records. Each test
 * is the text of a specification (EngineCase) against a source it scripts, and asserts the requests of each run,
 * sorted, as the items of a page send theirs at once and a feed reads its next page ahead.
 */
@ExtendWith(TestServerExtension.class)
class SkippedEntryTest {

    static final String TOPIC = "skipped";

    // a feed of entries, each stored by its detail
    static final String DETAILS = """
            specification SKIPPED "entries and their details" {
              uses api 1, jq 1
              topic "skipped"

              feed entries "https://source.test/entries?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  call detail(id = jq '.id')
                }
                next page = jq '.next'
              }

              get detail(id) "https://source.test/details/${id}" {
                store detail
              }
            }
            """;

    // every entry changed since the time the pass before started, less ten minutes, each stored by its detail
    static final String CARRIED = """
            specification SKIPPED "a window of time and the details" {
              uses api 1, jq 1
              topic "skipped"
              parameter since = "2026-01-01T00:00"

              feed changed "https://source.test/times?since=${since}&page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  call detail(id = jq '.id')
                }
                next page = jq '.next'
                carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm" in "UTC"
              }

              get detail(id) "https://source.test/details/${id}" {
                store detail
              }
            }
            """;

    // a list of accounts, each stored with the pages of its history, which a feed without items of its own reads: a
    // listing in the entry
    static final String NESTED = """
            specification SKIPPED "accounts and their history" {
              uses api 1, jq 1
              topic "skipped"

              get accounts "https://source.test/accounts" {
                items jq '.items[]' key jq '.id' {
                  store item
                  call history(account = jq '.id')
                }
              }

              feed history(account) "https://source.test/accounts/${account}/history?page=${page}" {
                start page = 0
                store "history-${page}"
                next page = jq '.next'
              }
            }
            """;

    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");

    @Inject
    TestServer testServer;

    // the source of the tests. Entries: page 0 gives e1, e2 and e3, page 1 gives e4 and e5 and no next page. Times:
    // the entries changed since a time and shown by the clock. Accounts: a1 and a2, each with a history of two pages. A
    // detail is its id
    static final class Source {

        private static final Map<String, String> CHANGED = new LinkedHashMap<>();

        static {
            CHANGED.put("a", "2026-12-10T07:00");
            CHANGED.put("b", "2026-12-10T07:56");
            CHANGED.put("c", "2026-12-10T08:02");
            CHANGED.put("d", "2026-12-10T08:06");
        }

        private volatile Instant now = EIGHT;

        Answer answer(Received request) {
            String path = request.path();
            if (path.startsWith("/details/")) {
                return Answer.json("{\"id\": \"" + path.substring("/details/".length()) + "\"}");
            }
            return switch (path) {
                case "/entries" -> "0".equals(request.query("page"))
                        ? items("{\"next\": 1}", "e1", "e2", "e3") : items("{}", "e4", "e5");
                case "/times" -> times(request.query("since"));
                case "/accounts" -> items("{}", "a1", "a2");
                case "/accounts/a1/history", "/accounts/a2/history" -> "0".equals(request.query("page"))
                        ? Answer.json("{\"next\": 1}") : Answer.json("{}");
                default -> Answer.text(404, "no " + path);
            };
        }

        private Answer times(String since) {
            String shown = LocalDateTime.ofInstant(now, ZoneOffset.UTC).toString();
            return items("{}", CHANGED.entrySet().stream()
                    .filter(entry -> entry.getValue().compareTo(since) >= 0 && entry.getValue().compareTo(shown) <= 0)
                    .map(Map.Entry::getKey).toArray(String[]::new));
        }

        // a page of items with the ids, its other fields those of the object given
        private static Answer items(String object, String... ids) {
            String items = Arrays.stream(ids).map(id -> "{\"id\": \"" + id + "\"}")
                    .collect(Collectors.joining(", "));
            String rest = object.substring(1, object.length() - 1);
            return Answer.json("{\"items\": [" + items + "]" + (rest.isBlank() ? "" : ", " + rest) + "}");
        }
    }

    static Source scripted(EngineCase engineCase) {
        Source source = new Source();
        engineCase.source().script(source::answer);
        return source;
    }

    // the requests of a run that ends as it should: the lines the source got in it, sorted
    static List<String> requests(EngineCase engineCase, String text, WorkerStatus status) throws InterruptedException {
        return requests(engineCase, status, () -> engineCase.run(text));
    }

    static List<String> requests(EngineCase engineCase, WorkerStatus status, Run run) throws InterruptedException {
        int before = engineCase.source().lines().size();
        Ending ending = run.run();
        assertEquals(status, ending.status(), ending.causes()::toString);
        List<String> lines = engineCase.source().lines();
        return lines.subList(before, lines.size()).stream().sorted().toList();
    }

    // a run of a case
    interface Run {
        Ending run() throws InterruptedException;
    }

    // the run that stops at e2 wrote e1: it asked page 0 and the details of e1 and e2, and of e3 or not, as e3 may
    // start before the refused publish stops the run; page 0 never completes, so it asks for no page after it. The
    // resumed run goes on in page 0 and asks e2's and e3's details, not e1's; the run after it reads the feed's last
    // page again and asks no detail, as it skips e4 and e5
    @Test
    @Timeout(60)
    void thatAResumedRunAsksNoDetailOfAnEntryItSkips() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            List<String> stopped = requests(engineCase, WorkerStatus.FAILED, () -> engineCase.run(DETAILS,
                    RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, "e2")));
            // one of two outcomes, each request once
            assertTrue(stopped.equals(List.of("GET /details/e1", "GET /details/e2", "GET /entries?page=0"))
                    || stopped.equals(List.of("GET /details/e1", "GET /details/e2", "GET /details/e3",
                    "GET /entries?page=0")), stopped::toString);
            assertEquals(List.of("e1"), engineCase.positions(TOPIC));

            assertEquals(List.of("GET /details/e2", "GET /details/e3", "GET /details/e4", "GET /details/e5",
                    "GET /entries?page=0", "GET /entries?page=1"),
                    requests(engineCase, DETAILS, WorkerStatus.COMPLETED));
            assertEquals(List.of("GET /entries?page=1"), requests(engineCase, DETAILS, WorkerStatus.COMPLETED));
            assertEquals(List.of("e1", "e2", "e3", "e4", "e5"), engineCase.positions(TOPIC));
        }
    }

    // the run at 08:04 lists b and c, and asks c's detail alone, b being in the overlap the run at 08:00 listed; the
    // run at 08:08 lists b, c and d, and asks d's alone
    @Test
    @Timeout(60)
    void thatACarriedRunAsksNoDetailOfTheOverlap() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Source source = scripted(engineCase);
            List<List<String>> runs = new ArrayList<>();
            for (int minutes : new int[]{0, 4, 8}) {
                Instant now = EIGHT.plus(Duration.ofMinutes(minutes));
                source.now = now;
                engineCase.settings().clock(Clock.fixed(now, ZoneOffset.UTC));
                runs.add(requests(engineCase, CARRIED, WorkerStatus.COMPLETED));
            }

            assertEquals(List.of(
                    List.of("GET /details/a", "GET /details/b", "GET /times?since=2026-01-01T00:00&page=0"),
                    List.of("GET /details/c", "GET /times?since=2026-12-10T07:50&page=0"),
                    List.of("GET /details/d", "GET /times?since=2026-12-10T07:54&page=0")), runs);
            assertEquals(List.of("a", "b", "c", "d"), engineCase.positions(TOPIC));
        }
    }

    // an account skipped as written still runs the feed of its history, a listing of its own (a feed without items,
    // as no items step is reached inside another), whose records go on as they would; its answers are not written
    @Test
    @Timeout(60)
    void thatASkippedEntryWithAListingOfItsOwnStillRunsIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            List<String> first = requests(engineCase, NESTED, WorkerStatus.COMPLETED);
            assertEquals(List.of("GET /accounts", "GET /accounts/a1/history?page=0", "GET /accounts/a1/history?page=1",
                    "GET /accounts/a2/history?page=0", "GET /accounts/a2/history?page=1"), first);

            assertEquals(first, requests(engineCase, NESTED, WorkerStatus.COMPLETED));
            assertEquals(List.of("a1", "a2"), engineCase.positions(TOPIC));
        }
    }
}
