package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A feed's restart line: the source refuses the first request of a pass that starts from what an earlier pass left
 * (a carried delta, the last page read again, a pass that goes on) with one of its statuses, and the feed starts a new
 * pass, which replaces the refused one and skips what it wrote: from the start of the pass, or from the start of the
 * feed without carried values when the refused request was the pass's first. A second refusal in a run fails it. Each
 * test is the text of a specification (EngineCase) against a source it scripts.
 */
class RestartTest {

    static final String TOPIC = "restarted";

    static final String DELTA = """
            specification RESTART "a delta that expires" {
              uses api 1, jq 1
              topic "restarted"

              feed changes "https://source.test/delta?token=${token}" {
                start token = "start"
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next token = jq '.next'
                carry token = jq '.delta'
                restart when status 410
              }
            }
            """;

    // the source: start gives d1 and d2 and the next page, p2 gives d3 and the delta t1, or t5 once listed again. Once
    // t1 has expired it is answered 410; once p2 has expired, it too; once everything has, start too
    static final class Source {

        volatile boolean deltaExpired;
        volatile boolean pageExpired;
        volatile boolean allExpired;
        volatile int status = 410;

        Answer answer(Received request) {
            String token = request.query("token");
            if (allExpired || deltaExpired && "t1".equals(token) || pageExpired && "p2".equals(token)) {
                return Answer.json(status, "{\"error\": \"expired\"}");
            }
            return switch (token) {
                case "start" -> Answer.json("{\"items\": [{\"id\": \"d1\"}, {\"id\": \"d2\"}], \"next\": \"p2\"}");
                case "p2" -> Answer.json("{\"items\": [{\"id\": \"d3\"}], \"delta\": \""
                        + (deltaExpired ? "t5" : "t1") + "\"}");
                default -> Answer.json("{\"items\": [], \"delta\": \"" + token + "\"}");
            };
        }
    }

    static Source scripted(EngineCase engineCase) {
        Source source = new Source();
        engineCase.source().script(source::answer);
        return source;
    }

    static void completed(EngineCase engineCase) throws InterruptedException {
        Ending ending = engineCase.run(DELTA);
        assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
    }

    // the pass records: where each is from, the page it starts at, and the status of a restart
    static List<String> passes(EngineCase engineCase) throws InterruptedException {
        return PageRecords.of(engineCase.store(), TOPIC).stream()
                .filter(written -> "pass".equals(written.position().kind())).map(written -> {
                    JsonNode mark = written.mark();
                    return mark.path("from").asText() + " " + mark.path("start").asText()
                            + (mark.has("status") ? " " + mark.get("status") : "");
                }).toList();
    }

    // the carried delta t1 has expired: 410, and the feed lists from its start again, without the carried delta, in a
    // new pass that writes every item again and ends with the delta t5
    @Test
    @Timeout(60)
    void thatARefusedCarriedDeltaStartsTheFeedOver() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase);
            source.deltaExpired = true;
            completed(engineCase);
            completed(engineCase);

            assertEquals(List.of("d1", "d2", "d3", "d1", "d2", "d3"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /delta?token=start", "GET /delta?token=p2", "GET /delta?token=t1",
                    "GET /delta?token=start", "GET /delta?token=p2", "GET /delta?token=t5"),
                    engineCase.source().lines());
            assertEquals(List.of("start start", "carried t1", "restart start 410", "carried t5"),
                    passes(engineCase));
        }
    }

    // a pass that goes on in a later run, refused at its page p2, starts over from the start of the pass and skips
    // what it wrote before: each item once
    @Test
    @Timeout(60)
    void thatARefusedPassThatGoesOnStartsOverFromItsStart() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            Ending refused = engineCase.run(DELTA, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, "d3"));
            assertEquals(RunStatus.FAILED, refused.status(), refused.causes()::toString);
            source.pageExpired = true;
            Ending again = engineCase.run(DELTA);
            assertEquals(RunStatus.FAILED, again.status(), "p2 is refused again after the start over");

            source.pageExpired = false;
            completed(engineCase);

            assertEquals(List.of("d1", "d2", "d3"), engineCase.positions(TOPIC));
            // the second run: p2 refused, the pass's start, p2 refused in the new pass and tried as any refused
            // request is (three attempts); the third run goes on at p2
            assertEquals(List.of("GET /delta?token=start", "GET /delta?token=p2", "GET /delta?token=p2",
                    "GET /delta?token=start", "GET /delta?token=p2", "GET /delta?token=p2", "GET /delta?token=p2",
                    "GET /delta?token=p2"), engineCase.source().lines());
            assertEquals(List.of("start start", "restart start 410"), passes(engineCase));
        }
    }

    // the observers count the pages in flight: the refused page is done for them, so every page started is complete
    @Test
    @Timeout(60)
    void thatEveryPageStartedIsCompleteAfterARestart() throws Exception {
        WorkerEventsRecorder recorder = new WorkerEventsRecorder();
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.listen(recorder);
            Source source = scripted(engineCase);
            completed(engineCase);
            source.deltaExpired = true;
            completed(engineCase);

            List<String> pages = recorder.events().stream().map(WorkerEventsRecorder.Recorded::name)
                    .filter(name -> name.equals("pageStarted") || name.equals("pageEntriesCompleted")).toList();
            assertEquals(5, pages.stream().filter("pageStarted"::equals).count(), pages::toString);
            assertEquals(5, pages.stream().filter("pageEntriesCompleted"::equals).count(), pages::toString);
        }
    }

    // a second refusal in a run fails it: the start, asked again, is refused too
    @Test
    @Timeout(60)
    void thatASecondRefusalFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase);
            source.allExpired = true;
            Ending ending = engineCase.run(DELTA);

            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("410"), ending.causes()::toString);
            assertEquals(List.of("start start", "carried t1", "restart start 410"), passes(engineCase));
        }
    }

    // a window of changes since a carried parameter, whose cursor its start asks for
    static final String WINDOW = """
            specification RESTART "a window that expires" {
              uses api 1, jq 1
              topic "restarted"
              parameter since = "0"

              feed changes "https://source.test/changes?cursor=${cursor}" {
                start cursor = get "https://source.test/start?since=${since}" jq '.cursor'
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next cursor = jq '.next'
                carry since = jq '.until'
                restart when status 410
              }
            }
            """;

    // the carried window since 10 has expired, which the start of the pass from it is answered 410 for: the feed lists
    // from its start again, without the carried value, in a new pass; the run after it asks from 10 again
    @Test
    @Timeout(60)
    void thatARefusedStartOfACarriedPassStartsTheFeedOver() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            AtomicBoolean expired = new AtomicBoolean();
            engineCase.source().script(request -> {
                if ("/start".equals(request.path())) {
                    String since = request.query("since");
                    return expired.get() && "10".equals(since) ? Answer.json(410, "{\"error\": \"expired\"}")
                            : Answer.json("{\"cursor\": \"c" + since + "\"}");
                }
                return "c0".equals(request.query("cursor"))
                        ? Answer.json("{\"items\": [{\"id\": \"w1\"}, {\"id\": \"w2\"}], \"until\": \"10\"}")
                        : Answer.json("{\"items\": [], \"until\": \"10\"}");
            });
            Ending first = engineCase.run(WINDOW);
            assertEquals(RunStatus.COMPLETED, first.status(), first.causes()::toString);
            expired.set(true);
            Ending restarted = engineCase.run(WINDOW);
            assertEquals(RunStatus.COMPLETED, restarted.status(), restarted.causes()::toString);
            expired.set(false);
            Ending after = engineCase.run(WINDOW);
            assertEquals(RunStatus.COMPLETED, after.status(), after.causes()::toString);

            assertEquals(List.of("w1", "w2", "w1", "w2"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /start?since=0", "GET /changes?cursor=c0", "GET /start?since=10",
                    "GET /start?since=0", "GET /changes?cursor=c0", "GET /start?since=10",
                    "GET /changes?cursor=c10"), engineCase.source().lines());
            assertEquals(List.of("start c0", "restart c0 410", "carried c10"), passes(engineCase));
        }
    }

    // a status the restart line does not name fails the run as any refusal does
    @Test
    @Timeout(60)
    void thatAnotherStatusFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            completed(engineCase);
            source.deltaExpired = true;
            source.status = 404;
            Ending ending = engineCase.run(DELTA);

            assertEquals(RunStatus.FAILED, ending.status());
            assertEquals(List.of("start start", "carried t1"), passes(engineCase));
        }
    }

    // a restart names refusals (a 4xx or a 5xx), each once, and none that dc answers itself: a 401 runs the login
    // again, a 429 or a 503 makes the host's limiter wait
    @Test
    void thatARestartIsChecked() {
        String error = "check.restart-status changes:restart statuses";
        assertEquals(List.of(error), codes(DELTA.replace("restart when status 410", "restart when status 410, 302")));
        assertEquals(List.of(error, error, error), codes(DELTA.replace("restart when status 410",
                "restart when status 401, 429, 503")));
        assertEquals(List.of(error), codes(DELTA.replace("restart when status 410", "restart when status 410, 410")));
    }

    private static List<String> codes(String text) {
        return SpecificationCheck.of(TextModels.read(text)).diagnostics().stream()
                .filter(diagnostic -> diagnostic.severity() == Diagnostic.Severity.ERROR)
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " " + diagnostic.field())
                .toList();
    }
}
