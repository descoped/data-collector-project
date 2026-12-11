package io.descoped.dc.core;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A journey by requests: its requests in order, each sent as a request of api is, its next values seen by the requests
 * after it, a wait that sends a request again until its answer matches, and the hand-over to api's steps on the last
 * answer, which see the journey's values. The journey writes nothing to the stream; its steps do. Each test is the
 * text of a specification (EngineCase) against a source it scripts.
 */
@ExtendWith(TestServerExtension.class)
class ApiJourneyTest {

    static final String TOPIC = "extract";

    // an extract job: create it, wait for it to be done, then hand over to a feed of its batches and to a store of the
    // last answer; the blank is the line of the wait, the second the lines of the create
    static final String EXTRACT = """
            specification EXTRACT "an extract job" {
              uses api 1, journey 1, jq 1
              topic "extract"
              parameter since = 7
              source "https://source.test" {
                header x-source = "the source"
              }

              journey extract {
                post "/jobs?since=${since}" {
                  body text "{\\"since\\": ${since}}"
                  %s
                  next jobId = jq '.id'
                }
                get "/jobs/${jobId}" {
                  next parts = jq '.parts'
                  %s
                }
                items jq '.summary[]' key jq '.id' {
                  store summary
                }
                call batches(jobId = jobId, parts = parts)
              }

              feed batches(jobId, parts) "/jobs/${jobId}/batches/${batch}?of=${parts}" {
                start batch = 0
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next batch = jq '.next'
              }
            }
            """;

    @Inject
    TestServer testServer;

    static String text(String create, String status) {
        return EXTRACT.formatted(create, status);
    }

    // the source: a job j1 of two parts, done after the given number of looks, and its two batches
    static Answer answer(Received request, AtomicInteger looks, int doneAfter) {
        return switch (request.path()) {
            case "/jobs" -> Answer.json(201, "{\"id\": \"j1\"}");
            case "/jobs/j1" -> Answer.json("{\"parts\": 2, \"status\": \""
                    + (looks.incrementAndGet() >= doneAfter ? "done" : "running")
                    + "\", \"summary\": [{\"id\": \"s1\"}]}");
            case "/jobs/j1/batches/0" -> Answer.json("{\"items\": [{\"id\": \"a\"}, {\"id\": \"b\"}], \"next\": 1}");
            case "/jobs/j1/batches/1" -> Answer.json("{\"items\": [{\"id\": \"c\"}], \"next\": null}");
            default -> Answer.json(404, "{}");
        };
    }

    EngineCase engineCase(AtomicInteger looks, int doneAfter) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> answer(request, looks, doneAfter));
        return engineCase;
    }

    // the requests in order, each with the values of those before it, as a request of the source: with its headers;
    // then the steps on the last answer, which see the journey's values, and the feed they call
    @Test
    @Timeout(60)
    void theRequestsRunInOrderAndTheStepsSeeTheirValues() throws Exception {
        try (EngineCase engineCase = engineCase(new AtomicInteger(), 1)) {
            Ending ending = engineCase.run(text("accept 201", ""));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /jobs?since=7", "GET /jobs/j1", "GET /jobs/j1/batches/0?of=2",
                    "GET /jobs/j1/batches/1?of=2"), engineCase.source().lines());
            Received create = engineCase.source().requests().getFirst();
            assertEquals("{\"since\": 7}", create.bodyText());
            assertEquals("the source", create.header("x-source"));
            assertEquals("the source", engineCase.source().requests().get(1).header("x-source"));
            assertEquals(List.of("s1", "a", "b", "c"), engineCase.positions(TOPIC));
        }
    }

    // a wait sends its request again, every so often, until the answer matches; its next values read that answer
    @Test
    @Timeout(60)
    void aWaitEndsWhenTheAnswerMatches() throws Exception {
        try (EngineCase engineCase = engineCase(new AtomicInteger(), 3)) {
            Ending ending = engineCase.run(text("accept 201",
                    "wait for jq '.status' = jq '\"done\"' every 50ms up to 30s"));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /jobs?since=7", "GET /jobs/j1", "GET /jobs/j1", "GET /jobs/j1",
                    "GET /jobs/j1/batches/0?of=2", "GET /jobs/j1/batches/1?of=2"), engineCase.source().lines());
            assertEquals(List.of("s1", "a", "b", "c"), engineCase.positions(TOPIC));
        }
    }

    // an answer that does not match when the next look would start past the wait's bound fails the run, and nothing
    // after it is sent or stored
    @Test
    @Timeout(60)
    void aWaitPastItsBoundFailsTheRun() throws Exception {
        try (EngineCase engineCase = engineCase(new AtomicInteger(), Integer.MAX_VALUE)) {
            Ending ending = engineCase.run(text("accept 201",
                    "wait for jq '.status' = jq '\"done\"' every 100ms up to 350ms"));

            assertEquals(RunStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("journey.timeout"), causes);
            List<String> lines = engineCase.source().lines();
            assertEquals("POST /jobs?since=7", lines.getFirst());
            assertTrue(lines.size() >= 2 && lines.size() <= 5, lines::toString);
            assertTrue(lines.stream().skip(1).allMatch("GET /jobs/j1"::equals), lines::toString);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // a status the request's accept lines do not take fails the run at that request, tried as any refused request
    // is: the next is not sent
    @Test
    @Timeout(60)
    void aRefusedStatusFailsTheRun() throws Exception {
        try (EngineCase engineCase = engineCase(new AtomicInteger(), 1)) {
            Ending ending = engineCase.run(text("", ""));

            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(engineCase.source().lines().stream().allMatch("POST /jobs?since=7"::equals),
                    engineCase.source().lines()::toString);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // a request of a journey follows its redirects one hop at a time, as any request does, with the source's headers
    // to the source's origin; the next values read the answer at the end of them
    @Test
    @Timeout(60)
    void aRequestFollowsItsRedirects() throws Exception {
        AtomicInteger looks = new AtomicInteger();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/jobs/j1" -> Answer.text(302, "");
                case "/moved/j1" -> Answer.json("{\"parts\": 2, \"status\": \"done\", \"summary\": [{\"id\": \"s1\"}]}");
                default -> answer(request, looks, 1);
            });
            engineCase.source().answerHeaders(request -> "/jobs/j1".equals(request.path())
                    ? Map.of("Location", "/moved/j1") : Map.of());
            Ending ending = engineCase.run(text("accept 201", ""));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /jobs?since=7", "GET /jobs/j1", "GET /moved/j1",
                    "GET /jobs/j1/batches/0?of=2", "GET /jobs/j1/batches/1?of=2"), engineCase.source().lines());
            assertEquals("the source", engineCase.source().requests().get(2).header("x-source"));
        }
    }

    // a URL a value of the journey fills in is the source's data: its host is held to the address guard, and one that
    // is a private address is refused before it is sent, naming the kind and never the address
    @Test
    @Timeout(60)
    void aHostAValueFillsInIsHeldToTheAddressGuard() throws Exception {
        String text = """
                specification LINK "a job at a link" {
                  uses api 1, journey 1, jq 1
                  topic "extract"
                  source "https://source.test"

                  journey extract {
                    post "/jobs" {
                      next status = jq '.status'
                    }
                    get "${status}" {
                    }
                    items jq '.items[]' key jq '.id' {
                      store job
                    }
                  }
                }
                """;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.allowRealRequests();
            engineCase.settings().resolve("intranet.test", "10.1.2.3");
            engineCase.source().script(_ -> Answer.json("{\"status\": \"https://intranet.test/jobs/j1\"}"));
            Ending ending = engineCase.run(text);

            assertEquals(RunStatus.FAILED, ending.status());
            assertEquals(List.of("POST /jobs"), engineCase.source().lines());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("address.refused") && causes.contains("a private address"), causes);
            assertFalse(causes.contains("10.1.2.3"), causes);
        }
    }
}
