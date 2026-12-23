package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A feed's carry lines: a value a pass ends with, read on the page where it ends, kept in the pass's end record once
 * every entry of the pass is written, and the next pass of the same values starts from it. A carried paging value is
 * the next pass's first page, its start not asked; a carried parameter of the specification is seen in the
 * parameter's place by the feed, and its start runs with it, unless the task gives the parameter a value. A pass that
 * goes on in a later run keeps what it started from. Each test is the text of a specification (EngineCase) against a
 * source it scripts.
 */
class CarryTest {

    static final String TOPIC = "carried";

    // a delta: pages of changes by a link, the last page with the link the next pass starts from
    static final String DELTA = """
            specification CARRY "a delta" {
              uses api 1, jq 1
              topic "carried"

              feed changes "https://source.test/delta?token=${token}" {
                start token = "start"
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next token = jq '.next'
                carry token = jq '.delta'
              }
            }
            """;

    // a window of time: every item changed since the parameter, which each pass carries from where it ended
    static final String WINDOW = """
            specification CARRY "a window" {
              uses api 1, jq 1
              topic "carried"
              parameter since = 0

              feed changed "https://source.test/changed?since=${since}&page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
                carry since = jq '.until'
              }
            }
            """;

    // a window of time: every record changed since the time the pass before started, less ten minutes
    static final String STARTED = """
            specification CARRY "a window of time" {
              uses api 1, jq 1
              topic "carried"
              parameter since = "2026-01-01T00:00"

              feed changed "https://source.test/times?since=${since}&page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
                carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm" in "UTC"
              }
            }
            """;

    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");

    // a source of records each changed at a time, which it shows once the clock has passed it: those changed since a
    // time, in the order they changed, on one page
    static final class Times {

        private static final Map<String, String> CHANGED = new LinkedHashMap<>();

        static {
            CHANGED.put("a", "2026-12-10T07:00");
            CHANGED.put("b", "2026-12-10T07:56");
            CHANGED.put("c", "2026-12-10T08:02");
            CHANGED.put("d", "2026-12-10T08:06");
        }

        private volatile Instant now = EIGHT;

        Answer answer(Received request) {
            String since = request.query("since");
            String shown = LocalDateTime.ofInstant(now, ZoneOffset.UTC).toString();
            String items = CHANGED.entrySet().stream()
                    .filter(entry -> entry.getValue().compareTo(since) >= 0 && entry.getValue().compareTo(shown) <= 0)
                    .map(entry -> "{\"id\": \"" + entry.getKey() + "\"}").collect(Collectors.joining(", "));
            return Answer.json("{\"items\": [" + items + "]}");
        }
    }

    // a run of the window at a time of the clock
    static Ending at(EngineCase engineCase, Times times, Instant now) throws InterruptedException {
        times.now = now;
        engineCase.settings().clock(Clock.fixed(now, ZoneOffset.UTC));
        return engineCase.run(STARTED);
    }

    // the source the tests script. The delta: the token start gives d1 and d2 and the next page, p2 gives d3 and the
    // delta t1; t1 gives nothing until the source grows, then d4, and the delta t2; t2 gives nothing. The window: since
    // 0, page 0 gives w1 and w2 and the next page, page 1 gives w3 and until 10; since 10 gives nothing until the source
    // grows, then w4, until 20
    static final class Source {

        private volatile boolean grown;

        void grow() {
            grown = true;
        }

        Answer answer(Received request) {
            if ("/changed".equals(request.path())) {
                return window(Long.parseLong(request.query("since")), Integer.parseInt(request.query("page")));
            }
            return switch (request.query("token")) {
                case "start" -> Answer.json("{\"items\": [{\"id\": \"d1\"}, {\"id\": \"d2\"}], \"next\": \"p2\"}");
                case "p2" -> Answer.json("{\"items\": [{\"id\": \"d3\"}], \"delta\": \"t1\"}");
                case "t1" -> Answer.json(grown ? "{\"items\": [{\"id\": \"d4\"}], \"delta\": \"t2\"}"
                        : "{\"items\": [], \"delta\": \"t1\"}");
                default -> Answer.json("{\"items\": [], \"delta\": \"t2\"}");
            };
        }

        private Answer window(long since, int page) {
            if (since == 0 && page == 0) {
                return Answer.json("{\"items\": [{\"id\": \"w1\"}, {\"id\": \"w2\"}], \"next\": 1}");
            }
            if (since == 0) {
                return Answer.json("{\"items\": [{\"id\": \"w3\"}], \"until\": 10}");
            }
            if (since == 10 && grown) {
                return Answer.json("{\"items\": [{\"id\": \"w4\"}], \"until\": 20}");
            }
            return Answer.json("{\"items\": [], \"until\": " + since + "}");
        }
    }

    static Source scripted(EngineCase engineCase) {
        Source source = new Source();
        engineCase.source().script(source::answer);
        return source;
    }

    static void completed(EngineCase engineCase, String text) throws InterruptedException {
        Ending ending = engineCase.run(text);
        assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
    }

    // the kinds of the records of the page topic, each with where its pass is from or what it carries
    static List<String> records(EngineCase engineCase) throws InterruptedException {
        return PageRecords.of(engineCase.store(), TOPIC).stream().map(written -> {
            JsonNode mark = written.mark();
            String kind = written.position().kind();
            return switch (kind) {
                case "pass" -> "pass " + mark.path("from").asText() + " " + mark.path("start").asText()
                        + (mark.has("carried") ? " carried " + mark.get("carried") : "");
                case "end" -> "end" + (mark.has("carry") ? " carry " + mark.get("carry") : "");
                default -> kind + " " + mark.path("page").asText();
            };
        }).toList();
    }

    // the first pass writes every change and ends with the delta t1; the next asks t1 alone, which has nothing yet,
    // and ends with it again; once the source grows, the pass after it writes d4 alone and ends with t2
    @Test
    @Timeout(60)
    void thatTheNextPassStartsFromTheValueThePassBeforeCarried() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase, DELTA);
            assertEquals(List.of("d1", "d2", "d3"), engineCase.positions(TOPIC));

            completed(engineCase, DELTA);
            source.grow();
            completed(engineCase, DELTA);

            assertEquals(List.of("d1", "d2", "d3", "d4"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /delta?token=start", "GET /delta?token=p2", "GET /delta?token=t1",
                    "GET /delta?token=t1"), engineCase.source().lines(), "a carried pass asks no start");
            assertEquals(List.of(
                    "pass start start", "page start", "page p2", "end carry {\"token\":\"t1\"}",
                    "pass carried t1 carried {\"token\":\"t1\"}", "end carry {\"token\":\"t1\"}",
                    "pass carried t1 carried {\"token\":\"t1\"}", "page t1", "end carry {\"token\":\"t2\"}"),
                    records(engineCase));
        }
    }

    // a pass that ends at a page without items keeps that page in its end record, as the source sent it: what it says
    // (the delta) is not lost
    @Test
    @Timeout(60)
    void thatAPageWithoutItemsWhereAPassEndsIsKeptInItsEnd() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            completed(engineCase, DELTA);
            completed(engineCase, DELTA);

            List<Message> records = Message.read(engineCase.store(), TOPIC + "-pages", Duration.ZERO);
            Message last = records.getLast();
            assertTrue(last.position().contains("\"kind\":\"end\""), last::position);
            assertEquals("{\"items\": [], \"delta\": \"t1\"}", new String(last.contents().get("page")));
            assertFalse(records.get(3).contents().containsKey("page"), "an end after a page with items holds no page");
        }
    }

    // a carried parameter is seen by the feed in its place: the second pass asks since 10 and its start is asked
    // again, at page 0; once the source grows, it writes w4 alone
    @Test
    @Timeout(60)
    void thatACarriedParameterIsSeenByTheFeed() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase, WINDOW);
            source.grow();
            completed(engineCase, WINDOW);

            assertEquals(List.of("w1", "w2", "w3", "w4"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /changed?since=0&page=0", "GET /changed?since=0&page=1",
                    "GET /changed?since=10&page=0"), engineCase.source().lines());
            assertEquals("pass carried 0 carried {\"since\":10}", records(engineCase).get(4));
        }
    }

    // a value the task gives a carried parameter wins over the carried value for that run: it is how a window is
    // run again
    @Test
    @Timeout(60)
    void thatAValueTheTaskGivesWinsOverTheCarriedValue() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            completed(engineCase, WINDOW);
            engineCase.worker(builder -> builder.parameter("since", "0"));
            completed(engineCase, WINDOW);

            assertEquals(List.of("GET /changed?since=0&page=0", "GET /changed?since=0&page=1",
                    "GET /changed?since=0&page=0", "GET /changed?since=0&page=1"), engineCase.source().lines());
        }
    }

    // a carried pass the run stopped in goes on in the next run with what it started from: since 10 again
    @Test
    @Timeout(60)
    void thatACarriedPassThatGoesOnKeepsWhatItStartedFrom() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase, WINDOW);
            source.grow();
            Ending refused = engineCase.run(WINDOW, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "w4"));
            assertEquals(RunStatus.FAILED, refused.status(), refused.causes()::toString);

            completed(engineCase, WINDOW);

            assertEquals(List.of("w1", "w2", "w3", "w4"), engineCase.positions(TOPIC));
            assertEquals("GET /changed?since=10&page=0", engineCase.source().lines().getLast(),
                    "the pass goes on at since 10");
        }
    }

    // a carry that finds nothing on the page its pass ends at fails the run, and no end is kept: the next run reads
    // that page again
    @Test
    @Timeout(60)
    void thatACarryThatFindsNothingFailsTheRunAndKeepsNoEnd() throws Exception {
        String missing = DELTA.replace("carry token = jq '.delta'", "carry token = jq '.missing'");
        try (EngineCase engineCase = EngineCase.of()) {
            scripted(engineCase);
            Ending ending = engineCase.run(missing);

            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("carry.missing: The feed 'changes' found no value for its "
                    + "carry token"), ending.causes()::toString);
            assertEquals(List.of("pass start start", "page start"), records(engineCase),
                    "the page the pass ends at is not kept, nor is the end");
        }
    }

    // a carried time is the time the pass started less its overlap, in its pattern and zone; the next pass asks from
    // it, and skips what the pass before it listed in the overlap: b, which the second pass skipped, the third skips
    // too, though it never wrote it. Runs at 08:00, 08:04 and 08:08 ask since 07:50 and 07:54
    @Test
    @Timeout(60)
    void thatACarriedTimeOverlapsAndSkipsWhatThePassBeforeListed() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Times times = new Times();
            engineCase.source().script(times::answer);
            for (int minutes : new int[]{0, 4, 8}) {
                Ending ending = at(engineCase, times, EIGHT.plus(Duration.ofMinutes(minutes)));
                assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            }

            assertEquals(List.of("a", "b", "c", "d"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /times?since=2026-01-01T00:00&page=0", "GET /times?since=2026-12-10T07:50&page=0",
                    "GET /times?since=2026-12-10T07:54&page=0"), engineCase.source().lines());
            List<JsonNode> passes = PageRecords.of(engineCase.store(), TOPIC).stream()
                    .filter(written -> "pass".equals(written.position().kind())).map(PageRecords::mark)
                    .toList();
            assertEquals(List.of("2026-12-10T08:00:00Z", "2026-12-10T08:04:00Z", "2026-12-10T08:08:00Z"),
                    passes.stream().map(mark -> mark.path("started").asText()).toList());
        }
    }

    // a pass from a carried time with an overlap that a run stopped in goes on in the next run, and still skips what
    // the pass before it listed: b, which the first pass wrote, is not written again when the pass of 08:07, stopped
    // at d, goes on at 08:08
    @Test
    @Timeout(60)
    void thatAResumedOverlappingPassSkipsWhatThePassBeforeListed() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Times times = new Times();
            engineCase.source().script(times::answer);
            assertEquals(RunStatus.COMPLETED, at(engineCase, times, EIGHT).status());
            Instant seven = EIGHT.plus(Duration.ofMinutes(7));
            times.now = seven;
            engineCase.settings().clock(Clock.fixed(seven, ZoneOffset.UTC));
            Ending refused = engineCase.run(STARTED, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "d"));
            assertEquals(RunStatus.FAILED, refused.status(), refused.causes()::toString);
            assertEquals(List.of("a", "b", "c"), engineCase.positions(TOPIC));

            Ending ending = at(engineCase, times, EIGHT.plus(Duration.ofMinutes(8)));
            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);

            assertEquals(List.of("a", "b", "c", "d"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /times?since=2026-01-01T00:00&page=0", "GET /times?since=2026-12-10T07:50&page=0",
                    "GET /times?since=2026-12-10T07:50&page=0"), engineCase.source().lines());
        }
    }

    // a pass that goes on in a later run keeps the time it started at: the run at 08:30 ends the pass of 08:00, which
    // carries 07:50
    @Test
    @Timeout(60)
    void thatAPassThatGoesOnKeepsTheTimeItStartedAt() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Times times = new Times();
            engineCase.source().script(times::answer);
            times.now = EIGHT;
            engineCase.settings().clock(Clock.fixed(EIGHT, ZoneOffset.UTC));
            Ending refused = engineCase.run(STARTED, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "b"));
            assertEquals(RunStatus.FAILED, refused.status(), refused.causes()::toString);

            Ending ending = at(engineCase, times, EIGHT.plus(Duration.ofMinutes(30)));
            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);

            assertEquals("end carry {\"since\":\"2026-12-10T07:50\"}", records(engineCase).getLast());
        }
    }

    // a carried time's pattern is one Java reads, of one width, so its values compare as text; its zone one Java knows
    @Test
    void thatACarriedTimeIsChecked() {
        String carry = "carry since = started minus 10m as \"uuuu-MM-dd'T'HH:mm\" in \"UTC\"";
        assertEquals(List.of(), codes(STARTED));
        assertEquals(List.of("check.carry-pattern changed:carry[0] pattern"),
                codes(STARTED.replace(carry, "carry since = started as \"d MMMM uuuu\"")));
        assertEquals(List.of("check.carry-pattern changed:carry[0] pattern"),
                codes(STARTED.replace(carry, "carry since = started as \"uuuu-MM-dd'T\"")));
        assertEquals(List.of("check.carry-pattern changed:carry[0] pattern"),
                codes(STARTED.replace(carry, "carry since = started as \"uuuu-MM-dd'T'HH:mmXXX\" in"
                        + " \"Europe/London\"")));
        assertEquals(List.of("check.carry-zone changed:carry[0] zone"),
                codes(STARTED.replace(carry, "carry since = started in \"Mars/Olympus\"")));
        assertEquals(List.of(), codes(STARTED.replace(carry, "carry since = started")));
    }

    // a carry names the paging value or a parameter of the specification, once; a carried parameter is stored, so
    // its name is not secret and its default reads no secret, setting or call
    @Test
    void thatACarryIsChecked() {
        String other = DELTA.replace("carry token = jq '.delta'", """
                carry other = jq '.delta'
                    carry token = jq '.delta'
                    carry token = jq '.next'""");
        assertEquals(List.of("check.carry-name changes:carry[0] name", "check.carry-name changes:carry[2] name"),
                codes(other));
        String secret = WINDOW.replace("parameter since = 0", "parameter since = 0\n  parameter apiToken = \"x\"")
                .replace("carry since = jq '.until'", "carry since = jq '.until'\n    carry apiToken = jq '.until'");
        assertEquals(List.of("check.carry-secret changed:carry[1] name"), codes(secret));
        String setting = WINDOW.replace("parameter since = 0", "parameter since = setting 'since'");
        assertEquals(List.of("check.carry-secret changed:carry[0] name"), codes(setting));
    }

    private static List<String> codes(String text) {
        return SpecificationCheck.of(TextModels.read(text)).diagnostics().stream()
                .filter(diagnostic -> diagnostic.severity() == Diagnostic.Severity.ERROR)
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " " + diagnostic.field())
                .toList();
    }
}
