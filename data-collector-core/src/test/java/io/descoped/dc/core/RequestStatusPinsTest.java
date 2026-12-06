package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.inject.Inject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what the engine does with the status of an answer (inventory group F): which statuses are accepted, which
 * are tried again and how often, the wait between attempts, a redirect, a request that times out, and `retry while`.
 * Each run is one GET of a page whose items are stored, against a source that answers the status the test gives. That a
 * stop ends `retry while` (E7) is pinned in StopPinsTest. EngineCase sets the wait between attempts to 0; a
 * test that pins the wait sets it to 150 ms, the engine's default without the setting (a case's setting cannot be taken
 * away).
 */
@ExtendWith(TestServerExtension.class)
class RequestStatusPinsTest {

    static final String TOPIC = "statuses";
    static final String ACCEPT_200_AND_404_WHEN_A = "accept 200, 404 when jq '.code' is \"A\"";
    static final String ITEMS_PATH = "/items";
    static final String PAGE_REQUEST = "GET " + ITEMS_PATH;
    static final String NAP = "data.collector.http.request.napOnRetryInMillis";
    // the refusal writes a no-break space between the status and its reason
    static final String NO_BREAK_SPACE = String.valueOf((char) 0xA0);
    static final String NO_RESPONSE = "IllegalStateException: No response received. An unhandled error occurred: https://source.test/items";

    // one GET of a page; the blank holds the request's lines (accept, retry while)
    static final String SPECIFICATION = """
            specification statuses "statuses" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "statuses"

              get list "https://source.test/items" {
                %s
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    // the same with an XML page, split with XPath
    static final String XML_SPECIFICATION = """
            specification statuses "statuses" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "statuses"

              get list "https://source.test/items" {
                %s
                items xpath '/page/item' key xpath '/item/id' {
                  store item
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    // a page of one item, with the status, and the code a `when` reads
    static Answer page(int status, String code) {
        return Answer.json(status, """
                {"code": "%s", "items": [{"id": "1"}]}""".formatted(code));
    }

    static Answer xmlPage(int status, String code) {
        return new Answer(status, "application/xml", """
                <page><code>%s</code><item><id>1</id></item></page>""".formatted(code).getBytes(StandardCharsets.UTF_8), Duration.ZERO);
    }

    static List<String> times(String line, int count) {
        return Collections.nCopies(count, line);
    }

    // F12, D1, F19: without an accept line only 200 passes. Any other status, a redirect too, fails the attempt; the
    // request is tried three times in all and the run fails with "No response received", the last refusal as its
    // cause. The refusal names the URL the request was sent to (after the host mapping), the status and its reason
    // as RFC 9110 names it (302 is "Found"), after a no-break space. A redirect is
    // not followed: its target is never asked for
    @ParameterizedTest
    @CsvSource({"201, Created", "302, Found", "404, Not Found", "500, Internal Server Error"})
    @Timeout(60)
    void thatAStatusOtherThan200FailsEachOfThreeAttemptsAndTheRun(int status, String reason) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> page(status, "A"));
            engineCase.source().answerHeaders(request -> Map.of("Location", "/simulated/scripted/elsewhere"));
            Ending ending = engineCase.run(SPECIFICATION.formatted(""));

            assertEquals(Status.FAILED, ending.status());
            assertEquals(times(PAGE_REQUEST, 3), engineCase.source().lines());
            List<String> causes = ending.causes();
            assertEquals(2, causes.size(), causes::toString);
            assertEquals(NO_RESPONSE, causes.get(0));
            String refusal = "HttpErrorException: Error dealing with response: " + URI.create(testServer.testURL("/")).resolve("/simulated/scripted/items")
                    + " [" + status + "]" + NO_BREAK_SPACE + reason + "\n";
            assertTrue(causes.get(1).startsWith(refusal), () -> refusal + " in " + causes);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // F19: with data.collector.http.followRedirects the client follows a redirect itself, to the place the source
    // names, on the host the request went to; the run sees only the answer at the end
    @Test
    @Timeout(60)
    void thatARedirectIsFollowedWhenTheConfigurationSaysSo() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.http.followRedirects", "normal");
            engineCase.source().script(request -> page(ITEMS_PATH.equals(request.path()) ? 302 : 200, "A"));
            engineCase.source().answerHeaders(request -> ITEMS_PATH.equals(request.path())
                    ? Map.of("Location", "/simulated/scripted/elsewhere") : Map.of());
            Ending ending = engineCase.run(SPECIFICATION.formatted(""));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(PAGE_REQUEST, "GET /elsewhere"), engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
        }
    }

    // the client follows a redirect inside one attempt, where no origin is checked: a specification that sends
    // credentials does not run with redirects followed, and the refusal names the key and never a value; nothing is
    // sent. With NEVER it runs
    static final String WITH_CREDENTIALS = """
            specification statuses "statuses" {
              uses api 1, auth 1, jq 1
              topic "statuses"
              source "https://source.test" {
                %s
              }
              %s

              get list "/items" {
                %s
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static Stream<Arguments> credentials() {
        String login = """
                auth api {
                    post "/token" {
                      next token = jq '.t'
                    }
                    header X-Session = "Bearer ${token}"
                  }""";
        return Stream.of(
                Arguments.of("normal", "header x-key = \"s3cr3t\"", "", "", false),
                Arguments.of("ALWAYS", "", login, "auth api", false),
                Arguments.of("always", "", "", "", true));
    }

    @ParameterizedTest
    @MethodSource("credentials")
    @Timeout(60)
    void thatARunWithCredentialsIsRefusedWhenRedirectsAreFollowed(String policy, String sourceLine, String login,
                                                                   String requestLine, boolean workerHeader) {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.http.followRedirects", policy);
            if (workerHeader) {
                engineCase.settings().header("x-worker", "s3cr3t");
            }
            String text = WITH_CREDENTIALS.formatted(sourceLine, login, requestLine);
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));
            assertEquals(List.of(Worker.REDIRECTS_WITH_CREDENTIALS), refused.diagnostics().stream()
                    .map(Diagnostic::code).toList());
            String message = refused.diagnostics().getFirst().message();
            assertTrue(message.contains("data.collector.http.followRedirects"), message);
            assertFalse(message.contains("s3cr3t"), message);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    @Test
    @Timeout(60)
    void thatARunWithCredentialsRunsWhenRedirectsAreNotFollowed() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.http.followRedirects", "never");
            engineCase.source().script(request -> page(200, "A"));
            Ending ending = engineCase.run(WITH_CREDENTIALS.formatted("header x-key = \"k\"", "", ""));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
        }
    }

    // D1: data.collector.http.request.retryCount is the number of attempts in all, within the retry budget of the
    // host, which allows three retries to a host that has not answered yet
    @ParameterizedTest
    @CsvSource({"1", "4"})
    @Timeout(60)
    void thatTheNumberOfAttemptsIsTheRetryCount(int retryCount) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.http.request.retryCount", String.valueOf(retryCount));
            engineCase.source().script(request -> page(500, "A"));
            Ending ending = engineCase.run(SPECIFICATION.formatted(""));

            assertEquals(Status.FAILED, ending.status());
            assertEquals(times(PAGE_REQUEST, retryCount), engineCase.source().lines());
            assertEquals(NO_RESPONSE, ending.causes().getFirst());
        }
    }

    // X24, W6: the engine waits the configured 150 ms (its default) after each failed attempt, the last one too,
    // before the run fails. The test pins lower bounds only, which a slow machine cannot break
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheEngineWaits150MillisecondsAfterEachFailedAttemptTheLastToo() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure(NAP, "150");
            engineCase.source().script(request -> page(500, "A"));
            EngineCase.Run run = engineCase.start(SPECIFICATION.formatted(""));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!run.hasEnded() && System.nanoTime() < deadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            Instant ended = Instant.now();
            Ending ending = run.awaitEnd();

            assertEquals(Status.FAILED, ending.status());
            List<Received> requests = engineCase.source().requests();
            assertEquals(3, requests.size());
            assertTrue(Duration.between(requests.get(0).at(), requests.get(1).at()).toMillis() >= 150, requests::toString);
            assertTrue(Duration.between(requests.get(1).at(), requests.get(2).at()).toMillis() >= 150, requests::toString);
            assertTrue(Duration.between(requests.get(2).at(), ended).toMillis() >= 150, "the wait follows the last attempt too");
        }
    }

    // F13, D15 and section 5 (`accept ... when` with jq): an accept line is a list of codes and ranges; a range takes
    // every code in it. A line with `when` passes its codes only when the query gives one of its values, for every
    // code of the line, 200 too; without an accept line for 200, a 200 is refused. A code that one line accepts
    // without `when` passes whatever its body, also when another line has a `when` for it. Accepted: one request and
    // the item stored; refused: three requests and the run fails
    static Stream<Arguments> accepts() {
        return Stream.of(
                Arguments.of("accept 200, 201", 201, "B", true),
                Arguments.of("accept 200, 201", 404, "B", false),
                Arguments.of("accept 200..299", 201, "B", true),
                Arguments.of("accept 200..299", 302, "B", false),
                Arguments.of("accept 404\n    accept 404 when jq '.code' is \"A\"", 404, "B", true),
                Arguments.of("accept 404 when jq '.code' is \"A\"", 404, "B", false),
                Arguments.of("accept 404 when jq '.code' is \"A\", \"B\"", 404, "B", true),
                Arguments.of("accept 404 when jq '.code' is \"A\", \"B\"", 200, "B", false),
                Arguments.of(ACCEPT_200_AND_404_WHEN_A, 200, "B", false),
                Arguments.of(ACCEPT_200_AND_404_WHEN_A, 200, "A", true),
                Arguments.of(ACCEPT_200_AND_404_WHEN_A, 404, "A", true));
    }

    @ParameterizedTest
    @MethodSource("accepts")
    @Timeout(60)
    void thatAnAcceptLinePassesItsCodesAndItsWhenReadsTheBody(String accept, int status, String code, boolean accepted) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> page(status, code));
            Ending ending = engineCase.run(SPECIFICATION.formatted(accept));

            assertEquals(accepted ? Status.COMPLETED : Status.FAILED, ending.status(), ending.causes()::toString);
            assertEquals(times(PAGE_REQUEST, accepted ? 1 : 3), engineCase.source().lines());
            assertEquals(accepted ? List.of("1") : List.of(), engineCase.positions(TOPIC));
        }
    }

    // D15: the same with `when` in XPath, on an XML body
    @ParameterizedTest
    @CsvSource({"A, true", "B, false"})
    @Timeout(60)
    void thatAWhenInXPathReadsAnXmlBody(String code, boolean accepted) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> xmlPage(404, code));
            Ending ending = engineCase.run(XML_SPECIFICATION.formatted("accept 404 when xpath '/page/code' is \"A\""));

            assertEquals(accepted ? Status.COMPLETED : Status.FAILED, ending.status(), ending.causes()::toString);
            assertEquals(times(PAGE_REQUEST, accepted ? 1 : 3), engineCase.source().lines());
        }
    }

    // X16, F14: `retry while` has no limit: while the source answers its status, the request is sent again, far
    // more often than the three attempts of a refusal, and then the run goes on
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatRetryWhileAsksAgainWithoutALimit() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> page(request.repeat() < 10 ? 404 : 200, "A"));
            Ending ending = engineCase.run(SPECIFICATION.formatted("retry while 404 every 1ms"));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(times(PAGE_REQUEST, 11), engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
        }
    }

    // F17, X15, F16, W5: a request that times out (data.collector.http.request.timeout.seconds) is aborted, and the
    // next attempt is sent; the source still works on the first when the second comes, so it has two at once. After
    // three attempts the run fails with the timeout as the cause. The source answers each attempt after 2 s: the first
    // while the run still waits for the third, and it sees that the client gave the first up. The test waits for the
    // source to have answered them all, so no request of this test is in flight when it ends
    @Test
    @Timeout(90)
    void thatARequestThatTimesOutIsAbortedAndTheNextAttemptIsSent() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            EngineCase.await(() -> engineCase.source().inFlight() == 0, "no request of an earlier test is in flight");
            engineCase.settings().configure("data.collector.http.request.timeout.seconds", "1");
            engineCase.source().script(request -> page(200, "A").after(Duration.ofSeconds(2)));
            Ending ending;
            try {
                ending = engineCase.run(SPECIFICATION.formatted(""));
            } finally {
                EngineCase.await(() -> engineCase.source().inFlight() == 0, "the source has answered every attempt");
            }

            assertEquals(Status.FAILED, ending.status());
            assertEquals(List.of(NO_RESPONSE, "ExecutionException: java.util.concurrent.TimeoutException", "TimeoutException: null"),
                    ending.causes());
            List<Received> requests = engineCase.source().requests();
            assertEquals(times(PAGE_REQUEST, 3), engineCase.source().lines());
            assertEquals(1, requests.get(0).inFlight());
            assertTrue(requests.get(1).inFlight() >= 2, () -> "the first attempt is still in flight: " + requests);
            assertEquals(List.of(), engineCase.positions(TOPIC));
            List<Received> abandoned = engineCase.source().abandoned();
            assertTrue(abandoned.contains(requests.getFirst()), () -> "the first attempt is given up by the client: " + abandoned);
        }
    }
}
