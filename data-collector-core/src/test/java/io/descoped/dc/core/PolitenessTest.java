package io.descoped.dc.core;

import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Politeness and retry as data (plan row 5.5), held since by the host limiter: what a source allows (at most n at once,
 * at most n per second, the caps of the host), a busy source answering 429 or 503 (Retry-After in seconds or as a date
 * pauses the host, the back-off without it, the bound on a wait), and dc's User-Agent. Each case is the text of a specification against the scripted source; the times asserted are those
 * the source saw, each with a margin a slow machine cannot break: a wait is asserted at least as long as asked, never
 * at most, except where a much longer wait (the back-off, set long) would be the wrong rule.
 */
@ExtendWith(TestServerExtension.class)
class PolitenessTest {

    static final String TOPIC = "polite";
    static final String LIST = "GET /items";
    static final int ITEMS = 20;
    // a back-off this long would show in a wait: a wait shorter than half of it is not the back-off's
    static final String LONG_BACKOFF = "PT10S";
    static final long HALF_THE_BACKOFF_MILLIS = 5_000;

    @Inject
    TestServer testServer;

    // a list of the items 1 to n
    static String items(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(id -> "{\"id\": \"" + id + "\"}")
                .collect(Collectors.joining(", ", "{\"items\": [", "]}"));
    }

    static List<String> positions(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(String::valueOf).toList();
    }

    // one request of a list of three items, which it stores
    static String list(String source) {
        return """
                specification POLITE "a list" {
                  uses api 1, jq 1
                  topic "polite"
                  %s

                  get list "/items" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """.formatted(source);
    }

    // a list whose every item calls for its document, the source's limits as given
    static String documents(String limits, String documentUrl) {
        return """
                specification POLITE "documents" {
                  uses api 1, jq 1
                  topic "polite"
                  source "https://source.test" {
                    limits {
                      %s
                    }
                  }

                  get list "/items" {
                    items jq '.items[]' key jq '.id' {
                      store item
                      call doc(id = jq '.id')
                    }
                  }

                  get doc(id) "%s" {
                    store doc
                  }
                }
                """.formatted(limits, documentUrl);
    }

    static long millisBetween(Received first, Received second) {
        return Duration.between(first.at(), second.at()).toMillis();
    }

    // ---- a busy source

    // 429 with Retry-After: 2, then the list: the second request comes 2 s after the first, not after the nap (0 in an
    // engine case) and not after the back-off (10 s), and the run collects the list as if it had answered at once
    @Test
    @Timeout(60)
    void thatA429WithRetryAfterInSecondsIsSentAgainAfterThoseSeconds() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.backoff.first", LONG_BACKOFF)
                    .configure("data.collector.http.backoff.max", LONG_BACKOFF);
            engineCase.source().script(request -> request.repeat() == 0 ? Answer.text(429, "busy")
                    : Answer.json(items(3)));
            engineCase.source().answerHeaders(request -> request.repeat() == 0 ? Map.of("Retry-After", "2")
                    : Map.of());

            Ending ending = engineCase.run(list("source \"https://source.test\""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of(LIST, LIST), engineCase.source().lines());
            long waited = millisBetween(requests.get(0), requests.get(1));
            assertTrue(waited >= 1_900 && waited < HALF_THE_BACKOFF_MILLIS, "waited as Retry-After says: " + waited);
            assertEquals(positions(3), engineCase.positions(TOPIC));
        }
    }

    // 503 with Retry-After as an HTTP date 3 s ahead (whole seconds, so 2 to 3 s from when it is read), then the list
    @Test
    @Timeout(60)
    void thatA503WithRetryAfterAsADateIsSentAgainAtThatTime() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.backoff.first", LONG_BACKOFF)
                    .configure("data.collector.http.backoff.max", LONG_BACKOFF);
            engineCase.source().script(request -> request.repeat() == 0 ? Answer.text(503, "maintenance")
                    : Answer.json(items(3)));
            engineCase.source().answerHeaders(request -> request.repeat() == 0
                    ? Map.of("Retry-After", DateTimeFormatter.RFC_1123_DATE_TIME.format(
                    ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(3)))
                    : Map.of());

            Ending ending = engineCase.run(list("source \"https://source.test\""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of(LIST, LIST), engineCase.source().lines());
            long waited = millisBetween(requests.get(0), requests.get(1));
            assertTrue(waited >= 1_500 && waited < HALF_THE_BACKOFF_MILLIS, "waited until the date: " + waited);
            assertEquals(positions(3), engineCase.positions(TOPIC));
        }
    }

    // a 429 without Retry-After backs off with full jitter: the first wait between none and all of backoff.first
    // (200 ms), the second of twice that, so neither is the long wait of a pause; after the third attempt the request
    // fails as any refused answer does, with the 429 as its cause
    @Test
    @Timeout(60)
    void thatA429WithoutRetryAfterBacksOffWithinTheAttempts() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.request.retryCount", "3")
                    .configure("data.collector.http.backoff.first", "PT0.2S")
                    .configure("data.collector.http.backoff.max", "PT1S");
            engineCase.source().script(request -> Answer.text(429, "busy"));

            Ending ending = engineCase.run(list("source \"https://source.test\""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            List<String> causes = ending.causes();
            assertTrue(causes.stream().anyMatch(cause -> cause.startsWith("IllegalStateException: No response"
                    + " received")), causes::toString);
            assertTrue(causes.stream().anyMatch(cause -> cause.startsWith("HttpErrorException: ")
                    && cause.contains("[429]") && cause.contains("Too Many Requests")), causes::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of(LIST, LIST, LIST), engineCase.source().lines(), "three attempts");
            long first = millisBetween(requests.get(0), requests.get(1));
            long second = millisBetween(requests.get(1), requests.get(2));
            assertTrue(first < 200 + 1_000, "at most 200 ms, with a margin: " + first);
            assertTrue(second < 400 + 1_000, "at most 400 ms, with a margin: " + second);
        }
    }

    // a Retry-After longer than retry-after.max fails the request at once, after one attempt, with a message that names
    // the key and not the wait; its cause is the refusal, which lists the answer's headers as every refusal does
    @Test
    @Timeout(60)
    void thatARetryAfterAboveTheBoundFailsTheRequestAtOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.retry-after.max", "PT2S");
            engineCase.source().script(request -> Answer.text(429, "busy"));
            engineCase.source().answerHeaders(request -> Map.of("Retry-After", "3600"));

            Ending ending = engineCase.run(list("source \"https://source.test\""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of(LIST), engineCase.source().lines(), "one attempt");
            List<String> causes = ending.causes();
            assertTrue(causes.stream().anyMatch(cause -> cause.startsWith("IllegalStateException: The source answered"
                    + " 429 and asks, with Retry-After, for a longer wait than data.collector.http.retry-after.max"
                    + " allows")), causes::toString);
            assertFalse(causes.getFirst().contains("3600"), causes::toString);
            assertTrue(causes.stream().anyMatch(cause -> cause.startsWith("HttpErrorException: ")
                    && cause.contains("[429]")), causes::toString);
        }
    }

    // a 429 that accept takes is the request's answer: it is not sent again. The limiter reads it all the same, so its
    // Retry-After (1 s) pauses the host: no request starts within it. And retry while 429 is the rule's: it waits its
    // own 200 ms, not the back-off
    @Test
    @Timeout(60)
    void thatA429AcceptOrRetryWhileTakesIsTheirs() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.backoff.first", LONG_BACKOFF)
                    .configure("data.collector.http.backoff.max", LONG_BACKOFF);
            engineCase.source().script(request -> switch (request.path()) {
                case "/items" -> Answer.json(items(2));
                case "/docs/1" -> Answer.json(429, "{\"busy\": true}");
                default -> request.repeat() < 2 ? Answer.text(429, "busy") : Answer.json("{}");
            });
            engineCase.source().answerHeaders(request -> request.path().equals("/docs/1")
                    ? Map.of("Retry-After", "1") : Map.of());

            Ending ending = engineCase.run("""
                    specification POLITE "accept and retry while" {
                      uses api 1, jq 1
                      topic "polite"
                      source "https://source.test"

                      get list "/items" {
                        items jq '.items[]' key jq '.id' {
                          call accepting(id = jq '.id')
                        }
                      }

                      get accepting(id) "/docs/${id}" {
                        accept 200, 429
                        store doc
                        call retrying(id)
                      }

                      get retrying(id) "/docs/${id}/retry" {
                        retry while 429 every 200ms
                        store retried
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> retried = engineCase.source().requests().stream()
                    .filter(request -> request.path().endsWith("/retry")).toList();
            assertEquals(List.of("GET /docs/1", "GET /docs/2"), engineCase.source().lines().stream()
                    .filter(line -> line.equals("GET /docs/1") || line.equals("GET /docs/2")).sorted().toList(),
                    "accept takes the 429 at once: one request each");
            assertEquals(6, retried.size(), "two refusals, then the document, for each item");
            Received told = engineCase.source().requests().stream().filter(request -> request.path().equals("/docs/1"))
                    .findFirst().orElseThrow();
            for (Received request : engineCase.source().requests()) {
                long after = millisBetween(told, request);
                assertFalse(after > 300 && after < 900, "no start within the host's pause: " + request + " " + after);
            }
            for (String path : List.of("/docs/1/retry", "/docs/2/retry")) {
                List<Received> of = retried.stream().filter(request -> request.path().equals(path)).toList();
                for (int i = 1; i < of.size(); i++) {
                    long waited = millisBetween(of.get(i - 1), of.get(i));
                    assertTrue(waited >= 200 && waited < HALF_THE_BACKOFF_MILLIS, "the rule's wait: " + waited);
                }
            }
            assertEquals(positions(2), engineCase.positions(TOPIC));
        }
    }

    // a stop ends the wait for a Retry-After at once
    @Test
    @Timeout(60)
    void thatAStopEndsTheWaitForARetryAfterAtOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.text(503, "maintenance"));
            engineCase.source().answerHeaders(request -> Map.of("Retry-After", "60"));

            Run run = engineCase.start(list("source \"https://source.test\""));
            EngineCase.await(() -> !engineCase.source().requests().isEmpty(), "the first attempt");
            Thread.sleep(200);
            long stopped = System.nanoTime();
            run.stop();
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.CANCELED, ending.status());
            assertTrue(Duration.ofNanos(System.nanoTime() - stopped).toSeconds() < 10, "the wait ended at the stop");
            assertEquals(List.of(LIST), engineCase.source().lines());
        }
    }

    // ---- what a source allows

    // at most 2 at once: twenty items, eight at once, each document answered after 150 ms; the source never has more
    // than two requests in flight, and has two
    @Test
    @Timeout(120)
    void thatAtMostNAtOnceHoldsAcrossTheItemsReadAtOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "8");
            engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(items(ITEMS))
                    : Answer.json("{}").after(Duration.ofMillis(150)));

            Ending ending = engineCase.run(documents("at most 2 at once", "/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(ITEMS + 1, engineCase.source().requests().size());
            assertEquals(2, engineCase.source().maxInFlight(), "at most two at once, and two");
            assertEquals(positions(ITEMS), engineCase.positions(TOPIC));
        }
    }

    // the limits hold for the host of the source's URL only: the documents on another host are sent as the items come
    @Test
    @Timeout(120)
    void thatTheLimitsHoldForTheSourcesHostOnly() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "8");
            engineCase.settings().route(testServer, "https://other.test", "scripted");
            engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(items(ITEMS))
                    : Answer.json("{}").after(Duration.ofMillis(300)));

            Ending ending = engineCase.run(documents("at most 1 at once", "https://other.test/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertTrue(engineCase.source().maxInFlight() > 1, "another host is not held: "
                    + engineCase.source().maxInFlight());
            assertEquals(positions(ITEMS), engineCase.positions(TOPIC));
        }
    }

    // at most 5 per second over a run of eleven requests: no second of it has more than five, with a margin of two for
    // requests a slow machine makes come close together on their way, and the run takes about the two seconds that
    // ten gaps of 200 ms are. Without the limit, the ten documents come within a few milliseconds
    @Test
    @Timeout(120)
    void thatAtMostNPerSecondHoldsOverARun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "8");
            engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(items(10))
                    : Answer.json("{}"));

            Ending ending = engineCase.run(documents("at most 5 per second", "/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(11, requests.size());
            for (Received from : requests) {
                long inASecond = requests.stream().filter(request -> !request.at().isBefore(from.at())
                        && Duration.between(from.at(), request.at()).toMillis() < 1_000).count();
                assertTrue(inASecond <= 5 + 2, "in the second from " + from + ": " + inASecond);
            }
            long span = millisBetween(requests.getFirst(), requests.getLast());
            assertTrue(span >= 1_700, "ten gaps of 200 ms: " + span);
            assertEquals(positions(10), engineCase.positions(TOPIC));
        }
    }

    // ---- the User-Agent

    // every request names dc, with the version of its engine module; the JDK's own is not sent
    @Test
    @Timeout(60)
    void thatEveryRequestSendsDcsUserAgent() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(items(1)));

            Ending ending = engineCase.run(list("source \"https://source.test\""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            String version = PolitenessTest.class.getModule().getDescriptor().rawVersion().orElseThrow();
            assertEquals(List.of("data-collector/" + version), request.headers().get("User-Agent"),
                    () -> "the version of the build: " + request.headers());
        }
    }

    // the configuration names another; a header of the source, or of the request, wins over both, in any case
    @Test
    @Timeout(60)
    void thatTheConfigurationTheSourceOrTheRequestSetsTheUserAgent() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.user-agent", "a-crawler/1 (ops@example.org)");
            engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(items(1))
                    : Answer.json("{}"));

            Ending configured = engineCase.run(list("source \"https://source.test\""));
            Ending bySource = engineCase.run(list("""
                    source "https://source.test" {
                        header User-Agent = "the-source/2"
                      }"""));
            Ending byRequest = engineCase.run("""
                    specification POLITE "the request's" {
                      uses api 1, jq 1
                      topic "polite-request"
                      source "https://source.test"

                      get list "/items" {
                        header user-agent = "the-request/3"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            for (Ending ending : List.of(configured, bySource, byRequest)) {
                assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            }
            List<String> agents = engineCase.source().requests().stream()
                    .map(request -> request.headers().entrySet().stream()
                            .filter(header -> header.getKey().equalsIgnoreCase("User-Agent"))
                            .flatMap(header -> header.getValue().stream())
                            .collect(Collectors.joining(" | ")))
                    .toList();
            assertEquals(List.of("a-crawler/1 (ops@example.org)", "the-source/2", "the-request/3"), agents);
        }
    }

    // ---- the dry run

    // a dry run is as it was: it waits for no limit and no Retry-After, a 429 is refused at once as any answer accept
    // does not take, and the request it tells has the headers of the text, without dc's User-Agent
    @Test
    @Timeout(60)
    void thatTheDryRunIsUnchanged() {
        long started = System.nanoTime();
        DryRun.Result result = DryRun.run(TextModels.read(documents("""
                at most 1 at once
                      at most 1 per minute""", "/docs/${id}")), "list",
                new DryRun.SavedResponse(429, Map.of("Retry-After", List.of("30")),
                        "busy".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(), Map.of());

        assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 10, "no wait");
        assertTrue(result.failure().startsWith("IllegalStateException: No response received"), result.failure());
        assertTrue(result.failure().contains("[429]"), result.failure());
        assertFalse(result.request().headers().keySet().stream().anyMatch("User-Agent"::equalsIgnoreCase),
                () -> result.request().headers().toString());
        assertNull(result.ends());
    }
}
