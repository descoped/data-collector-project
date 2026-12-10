package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.util.List;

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
@ExtendWith(TestServerExtension.class)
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

    @Inject
    TestServer testServer;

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
                case "t1" -> grown ? Answer.json("{\"items\": [{\"id\": \"d4\"}], \"delta\": \"t2\"}")
                        : Answer.json("{\"items\": [], \"delta\": \"t1\"}");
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
        assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
    }

    // the kinds of the records of the page topic, each with where its pass is from or what it carries
    static List<String> records(EngineCase engineCase) throws InterruptedException {
        return PageRecords.of(engineCase.store(), TOPIC).stream().map(record -> {
            JsonNode mark = record.mark();
            String kind = record.position().kind();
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
        try (EngineCase engineCase = EngineCase.of(testServer)) {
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
        try (EngineCase engineCase = EngineCase.of(testServer)) {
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
        try (EngineCase engineCase = EngineCase.of(testServer)) {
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
        try (EngineCase engineCase = EngineCase.of(testServer)) {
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
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Source source = scripted(engineCase);
            completed(engineCase, WINDOW);
            source.grow();
            Ending refused = engineCase.run(WINDOW, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "w4"));
            assertEquals(WorkerStatus.FAILED, refused.status(), refused.causes()::toString);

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
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            scripted(engineCase);
            Ending ending = engineCase.run(missing);

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("carry.missing: The feed 'changes' finds no value of its"
                    + " carry token"), ending.causes()::toString);
            assertEquals(List.of("pass start start", "page start"), records(engineCase),
                    "the page the pass ends at is not kept, nor is the end");
        }
    }

    // a carry names the paging value or a parameter of the specification, once; a carried parameter is stored, so
    // its name is not secret and its default reads no secret, setting or call
    @Test
    void thatACarryIsChecked() {
        String other = DELTA.replace("carry token = jq '.delta'", "carry other = jq '.delta'\n"
                + "    carry token = jq '.delta'\n    carry token = jq '.next'");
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
