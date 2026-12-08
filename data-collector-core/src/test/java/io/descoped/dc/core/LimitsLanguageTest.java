package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.descoped.dc.core.HostLimiterTest.documentRequests;
import static io.descoped.dc.core.HostLimiterTest.documents;
import static io.descoped.dc.core.HostLimiterTest.documentsAt;
import static io.descoped.dc.core.HostLimiterTest.items;
import static io.descoped.dc.core.HostLimiterTest.limits;
import static io.descoped.dc.core.HostLimiterTest.listOrDocument;
import static io.descoped.dc.core.HostLimiterTest.positions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The words of a limits block in a run (the host limiter plan, section 8): each case the text of a specification against
 * the scripted source, asserting what a caller sees: the requests the source got, how the run ended, and the limiter's
 * events. Each case sets the run's threads itself.
 */
@ExtendWith(TestServerExtension.class)
class LimitsLanguageTest {

    @Inject
    TestServer testServer;

    // a JSON body of more than a kilobyte: content, not a block page
    static String padded(String json) {
        return json.substring(0, json.length() - 1) + ", \"pad\": \"" + "x".repeat(1_200) + "\"}";
    }

    // A status the text says is busy: the 420 with Retry-After: 2 pauses the host, as a 429 does: no request of the
    // run starts within the pause but one already on its way, the limit is cut, and the run completes
    @Test
    @Timeout(120)
    void thatAStatusTheTextSaysIsBusyCutsAndPausesTheHost() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "4");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> "/docs/5".equals(request.path()) && request.repeat() == 0
                    ? Answer.text(420, "enhance your calm") : listOrDocument(request, 20, Duration.ofMillis(10)));
            engineCase.source().answerHeaders(request -> "/docs/5".equals(request.path()) && request.repeat() == 0
                    ? Map.of("Retry-After", "2") : Map.of());

            Ending ending = engineCase.run(documents("busy", limits("busy when status 420"), "/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Instant told = documentRequests(engineCase, "/docs/5").getFirst().at();
            for (Received request : engineCase.source().requests()) {
                long after = Duration.between(told, request.at()).toMillis();
                assertFalse(after > 300 && after < 1_900, "no start within the pause: " + request + " " + after
                        + " ms after the 420");
            }
            assertEquals(List.of("source.test: status 420, which the text says is busy with Retry-After"),
                    limits.paused);
            assertFalse(limits.to.isEmpty(), "the limit was cut");
            assertTrue(limits.to.getFirst() < 4, "cut below the threads: " + limits.to);
            assertEquals(2, documentRequests(engineCase, "/docs/5").size(), "sent again after the pause");
            assertEquals(positions(20), engineCase.positions("busy"));
        }
    }

    // The same 420 without the line is no busy source: the request fails as any answer accept does not take
    @Test
    @Timeout(60)
    void thatTheStatusWithoutTheLineIsNoBusySource() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.http.request.retryCount", "1");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> "/docs/5".equals(request.path())
                    ? Answer.text(420, "enhance your calm") : listOrDocument(request, 10, Duration.ZERO));
            engineCase.source().answerHeaders(request -> "/docs/5".equals(request.path())
                    ? Map.of("Retry-After", "2") : Map.of());

            Ending ending = engineCase.run(documents("not-busy", "", "/docs/${id}"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of(), limits.paused);
        }
    }

    // A status the text says is a block: the run fails saying which host and why, and no request to the host starts
    // after it but those already on their way
    @Test
    @Timeout(60)
    void thatAStatusTheTextSaysIsABlockStopsTheHost() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "3");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> "/docs/4".equals(request.path())
                    ? Answer.text(451, "unavailable for legal reasons")
                    : listOrDocument(request, 30, Duration.ofMillis(20)));

            Ending ending = engineCase.run(documents("blocked-status", limits("blocked when status 451"),
                    "/docs/${id}"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            // the request that met the block, or one that came to the host after it, which also says when it ends
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("HostBlockedException: The host"
                    + " source.test blocked dc (status 451, which the text says is a block): its requests are not"
                    + " sent while the block holds")), ending.causes()::toString);
            Instant block = documentRequests(engineCase, "/docs/4").getFirst().at();
            long later = documentRequests(engineCase, "/docs/").stream()
                    .filter(request -> Duration.between(block, request.at()).toMillis() > 300).count();
            assertEquals(0, later, "no request to the host starts after the block");
            assertEquals(1, documentRequests(engineCase, "/docs/4").size(), "a block is not tried again");
            assertEquals(List.of("source.test: status 451, which the text says is a block"), limits.blocked);
        }
    }

    // A 2xx answer under the size the text gives is a block page: the documents are padded above a kilobyte, and the
    // fourth is a short 200
    @Test
    @Timeout(60)
    void thatAnAnswerUnderTheSizeIsABlockPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> switch (request.path()) {
                case "/items" -> Answer.json(padded(items(10)));
                case "/docs/4" -> Answer.json("{\"denied\": true}");
                default -> Answer.json(padded("{\"id\": 1}"));
            });

            Ending ending = engineCase.run(documents("blocked-size", limits("blocked when body under 1 KB"),
                    "/docs/${id}"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("HostBlockedException: The host"
                    + " source.test blocked dc (an answer 200 smaller than the text says content is)")),
                    ending.causes()::toString);
            assertEquals(List.of("source.test: an answer 200 smaller than the text says content is"), limits.blocked);
        }
    }

    // The size of a block page is read in the content of the run's own requests alone: a login's short token answer on
    // the same host, and a 204, which has no body, are no blocks; the documents, padded above a kilobyte, are content
    @Test
    @Timeout(60)
    void thatTheSizeIsNotReadInALoginsAnswerNorInABodilessOne() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "2");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json("{\"access_token\": \"tok\"}");
                case "/items" -> Answer.json(padded(items(6)));
                case "/docs/3" -> new Answer(204, null, new byte[0], Duration.ZERO);
                default -> Answer.json(padded("{\"id\": 1}"));
            });

            Ending ending = engineCase.run("""
                    specification LIMITED "size" {
                      uses api 1, auth 1, jq 1
                      topic "size"
                      source "https://source.test" {
                        limits {
                          blocked when body under 1 KB
                        }
                      }

                      auth api {
                        post "https://source.test/token" {
                          body form "grant_type=client_credentials"
                          next token = jq '.access_token'
                        }
                        header X-Session = "Bearer ${token}"
                      }

                      get list "/items" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "/docs/${id}" {
                        auth api
                        accept 200, 204
                        store doc
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(), limits.blocked);
            assertEquals(1, documentRequests(engineCase, "/token").size());
            assertEquals(positions(6), engineCase.positions("size"));
        }
    }

    // start with 1 at once under at most 4: the host starts at one, the first window of answers (five) one at a time,
    // then learns up, never past four
    @Test
    @Timeout(120)
    void thatStartWithIsWhereTheHostStarts() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "8");
            engineCase.source().script(request -> listOrDocument(request, 40, Duration.ofMillis(20)));

            Ending ending = engineCase.run(documents("start", limits("""
                    at most 4 at once
                          start with 1 at once"""), "/docs/${id}"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> documents = documentRequests(engineCase, "/docs/");
            assertEquals(List.of(1, 1, 1, 1), documents.subList(0, 4).stream().map(Received::inFlight).toList(),
                    "one at a time while the first window is answered");
            int most = engineCase.source().maxInFlight();
            assertTrue(most >= 2 && most <= 4, "learns up within the cap: " + most);
            assertEquals(positions(40), engineCase.positions("start"));
        }
    }

    // The source at most 4 at once, the host of its login and files (auth.test) at most 1 at once: the login's token
    // request and the files go to auth.test one at a time, while the documents of the source go four at once
    @Test
    @Timeout(120)
    void thatLimitsForHoldsTheOtherHost() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "8");
            engineCase.settings().route(testServer, "https://auth.test", "scripted");
            AtomicInteger atAuth = new AtomicInteger();
            AtomicInteger mostAtAuth = new AtomicInteger();
            AtomicInteger atSource = new AtomicInteger();
            AtomicInteger mostAtSource = new AtomicInteger();
            engineCase.source().script(request -> {
                if (request.path().equals("/items")) {
                    return Answer.json(items(24));
                }
                boolean auth = request.path().startsWith("/auth/");
                AtomicInteger at = auth ? atAuth : atSource;
                (auth ? mostAtAuth : mostAtSource).accumulateAndGet(at.incrementAndGet(), Math::max);
                try {
                    TimeUnit.MILLISECONDS.sleep(30);
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                } finally {
                    at.decrementAndGet();
                }
                return request.path().equals("/auth/token") ? Answer.json("{\"access_token\": \"tok\"}")
                        : Answer.json("{}");
            });

            Ending ending = engineCase.run("""
                    specification LIMITED "limits for" {
                      uses api 1, auth 1, jq 1
                      topic "for"
                      source "https://source.test" {
                        limits {
                          at most 4 at once
                        }
                        limits for "https://auth.test" {
                          at most 1 at once
                        }
                      }

                      auth api {
                        post "https://auth.test/auth/token" {
                          body form "grant_type=client_credentials"
                          next token = jq '.access_token'
                        }
                        header X-Session = "Bearer ${token}"
                      }

                      get list "/items" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                          call file(id = jq '.id')
                        }
                      }

                      get doc(id) "/docs/${id}" {
                        auth api
                        store doc
                      }

                      get file(id) "https://auth.test/auth/files/${id}" {
                        store file
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, mostAtAuth.get(), "auth.test one at a time");
            assertTrue(mostAtSource.get() >= 2 && mostAtSource.get() <= 4, "the source up to four: "
                    + mostAtSource.get());
            assertEquals(24, documentRequests(engineCase, "/auth/files/").size());
            assertEquals(1, documentRequests(engineCase, "/auth/token").size());
            assertEquals(positions(24), engineCase.positions("for"));
        }
    }

    // The retry allowance of a host is the places of every run on it: run a (three threads) waits for its list while
    // run b (three threads) is answered 400 every time (the request's fault: no cut, so b never waits for a's place);
    // b's request is tried once and retried six times, not three as a run alone on the host is
    @Test
    @Timeout(60)
    void thatTheRetryAllowanceIsThePlacesOfEveryRunOnTheHost() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.worker.threads", "3")
                    .configure("data.collector.http.request.retryCount", "12")
                    .configure("data.collector.http.request.napOnRetryInMillis", "10");
            HostLimiterTest.Limits limits = new HostLimiterTest.Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> switch (request.path()) {
                case "/a/items" -> Answer.json(items(1)).after(Duration.ofSeconds(4));
                case "/b/items" -> Answer.text(400, "bad request");
                default -> Answer.json("{}");
            });

            Run a = engineCase.start(documentsAt("allowance-a", "", "a"));
            EngineCase.await(() -> !documentRequests(engineCase, "/a/items").isEmpty(), "run a is on the host");
            Ending ofB = engineCase.run(documentsAt("allowance-b", "", "b"));
            Ending ofA = a.awaitEnd();

            assertEquals(WorkerStatus.FAILED, ofB.status());
            assertEquals(7, documentRequests(engineCase, "/b/items").size(),
                    () -> "one attempt and six retries: " + engineCase.source().lines());
            assertTrue(ofB.causes().getFirst().startsWith("IllegalStateException: No response received. The retry"
                    + " budget of the host is spent"), ofB.causes()::toString);
            assertEquals(WorkerStatus.COMPLETED, ofA.status(), ofA.causes()::toString);
            assertEquals(List.of("1"), engineCase.positions("allowance-a"));
        }
    }
}
