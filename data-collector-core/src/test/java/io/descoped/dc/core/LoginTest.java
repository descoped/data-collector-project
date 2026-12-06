package io.descoped.dc.core;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A declared login (auth), written as text and run against the scripted source: it runs before the first request
 * that uses it, once for many requests at once; it runs again on a 401 and when its headers expire; a login that
 * fails fails the run; its values never reach the health, a failure, a manifest or a dry run's answer.
 *
 * The login sends POST /token, whose answer gives the token and its time to live; the page lists items and each item
 * calls a detail that uses the login. The page itself does not use it, so the items ask for the login at once.
 */
@ExtendWith(TestServerExtension.class)
class LoginTest {

    static final String TOKEN_LINE = "POST /token";
    static final String SECRET = "s3cr3t-pw";

    // the blank is the expires line, or nothing
    static final String SPECIFICATION = """
            specification LOGIN "a declared login" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "login"
              source "https://source.test"
              parameter password = "%s"

              auth api {
                post "https://source.test/token" {
                  body form "grant_type=password&password=${password}"
                  next token = jq '.access_token'
                  %s
                }
                header X-Session = "Bearer ${token}"
              }

              get page "https://source.test/page" {
                items jq '.items[]' key jq '.id' {
                  store item
                  call detail(id = jq '.id')
                }
              }

              get detail(id) "https://source.test/detail/${id}" {
                auth api
                store detail
              }
            }
            """;

    static final String PAGE = """
            {"items": [{"id": "1"}, {"id": "2"}, {"id": "3"}, {"id": "4"}, {"id": "5"}, {"id": "6"}]}""";

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    static String specification(String expires) {
        return SPECIFICATION.formatted(SECRET, expires);
    }

    static String tokenAnswer(int number, String expiresIn) {
        return "{\"access_token\": \"tok-" + number + "\", \"expires_in\": " + expiresIn + "}";
    }

    static List<Received> lines(EngineCase engineCase, String prefix) {
        return engineCase.source().requests().stream().filter(request -> request.line().startsWith(prefix)).toList();
    }

    // many items need the login at once: one login runs, its answer slow, and every detail carries its header
    @Test
    @Timeout(120)
    void thatManyRequestsAtOnceWaitForOneLogin() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.worker.threads", "6");
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(logins.incrementAndGet(), "1200")).after(Duration.ofMillis(300));
                case "/page" -> Answer.json(PAGE);
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(specification("expires after jq '.expires_in' seconds"));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, lines(engineCase, TOKEN_LINE).size(), engineCase.source().lines()::toString);
            Received token = lines(engineCase, TOKEN_LINE).getFirst();
            assertEquals("grant_type=password&password=" + SECRET, token.bodyText());
            List<Received> details = lines(engineCase, "GET /detail/");
            assertEquals(6, details.size(), details::toString);
            details.forEach(detail -> assertEquals("Bearer tok-1", detail.header("X-Session"), detail::toString));
            assertNull(lines(engineCase, "GET /page").getFirst().header("X-Session"), "the page uses no login");
            assertEquals(List.of("1", "2", "3", "4", "5", "6"), engineCase.positions("login"));
        }
    }

    // the details refused with the first token renew the login once, and each is sent again once with the second
    @Test
    @Timeout(120)
    void thatA401RenewsTheLoginOnceAndSendsTheRequestAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.worker.threads", "6");
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(logins.incrementAndGet(), "1200"));
                case "/page" -> Answer.json(PAGE);
                default -> "Bearer tok-1".equals(request.header("X-Session"))
                        ? Answer.json(401, "{\"error\": \"expired\"}")
                        : Answer.json("{}");
            });

            Ending ending = engineCase.run(specification(""));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(2, lines(engineCase, TOKEN_LINE).size(), engineCase.source().lines()::toString);
            List<Received> details = lines(engineCase, "GET /detail/");
            for (String id : List.of("1", "2", "3", "4", "5", "6")) {
                List<String> sent = details.stream().filter(detail -> detail.path().equals("/detail/" + id))
                        .map(detail -> detail.header("X-Session")).toList();
                assertEquals("Bearer tok-2", sent.getLast(), () -> id + ": " + sent);
                assertTrue(sent.size() <= 2, () -> id + " is sent again once at most: " + sent);
            }
            assertEquals(List.of("1", "2", "3", "4", "5", "6"), engineCase.positions("login"));
        }
    }

    // a second 401 is the request's failure, at once: no attempt after it, and the login ran twice
    @Test
    @Timeout(120)
    void thatASecond401FailsTheRequest() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(logins.incrementAndGet(), "1200"));
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}]}");
                default -> Answer.json(401, "{\"error\": \"refused\"}");
            });

            Ending ending = engineCase.run(specification(""));

            assertEquals(Status.FAILED, ending.status());
            assertEquals(2, lines(engineCase, TOKEN_LINE).size(), engineCase.source().lines()::toString);
            assertEquals(List.of("Bearer tok-1", "Bearer tok-2"), lines(engineCase, "GET /detail/").stream()
                    .map(detail -> detail.header("X-Session")).toList());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("[401]"), causes);
            assertFalse(causes.contains("tok-"), causes);
        }
    }

    // headers that expired are renewed before the next request that uses them: one item at a time, and a token that
    // holds for no time, so each detail runs the login first
    @Test
    @Timeout(120)
    void thatTheLoginRunsAgainWhenItsHeadersExpire() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.worker.threads", "1");
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(logins.incrementAndGet(), "0"));
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}, {\"id\": \"3\"}]}");
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(specification("expires after jq '.expires_in' seconds"));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /page", TOKEN_LINE, "GET /detail/1", TOKEN_LINE, "GET /detail/2", TOKEN_LINE,
                    "GET /detail/3"), engineCase.source().lines());
            assertEquals(List.of("Bearer tok-1", "Bearer tok-2", "Bearer tok-3"), lines(engineCase, "GET /detail/")
                    .stream().map(detail -> detail.header("X-Session")).toList());
        }
    }

    // a time to live of a whole hour holds for the run: one login
    @Test
    @Timeout(120)
    void thatHeadersThatHaveNotExpiredAreKept() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.worker.threads", "1");
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(1, "3600"));
                case "/page" -> Answer.json(PAGE);
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(specification("expires after jq '.expires_in' seconds"));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, lines(engineCase, TOKEN_LINE).size(), engineCase.source().lines()::toString);
        }
    }

    // a time to live too long to count in milliseconds (1e16 seconds) holds for the run: one login, never a time that
    // wraps round to one in the past
    @Test
    @Timeout(120)
    void thatATimeToLiveTooLongToCountHoldsForTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.worker.threads", "1");
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(1, "1e16"));
                case "/page" -> Answer.json(PAGE);
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(specification("expires after jq '.expires_in' seconds"));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, lines(engineCase, TOKEN_LINE).size(), engineCase.source().lines()::toString);
        }
    }

    // a login's second request sends what its first gave under a header of any name, one no rule takes as secret; when the source refuses it, the
    // failure masks that header
    @Test
    @Timeout(120)
    void thatAHeaderALoginRequestSendsIsMaskedInAFailure() throws Exception {
        String text = specification("").replace("""
                    header X-Session = "Bearer ${token}"
                """, """
                    get "https://source.test/exchange" {
                      header X-Exchange = "${token}"
                      next session = body
                    }
                    header X-Session = "Bearer ${session}"
                """);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(9, "1200"));
                case "/exchange" -> Answer.json(500, "{\"error\": \"down\"}");
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}]}");
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(text);

            assertEquals(Status.FAILED, ending.status());
            assertEquals("tok-9", lines(engineCase, "GET /exchange").getFirst().header("X-Exchange"), "it is sent");
            String failure = CommonUtils.captureStackTrace(ending.failure()) + ending.causes();
            assertTrue(failure.contains("X-Exchange"), failure);
            assertFalse(failure.contains("tok-9"), failure);
        }
    }

    // a login that fails fails the run: no detail is sent, nothing of the item after it is stored, and the failure
    // names the login, not its secrets
    @Test
    @Timeout(120)
    void thatALoginThatFailsFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(500, "{\"error\": \"down\"}");
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}]}");
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(specification(""));

            assertEquals(Status.FAILED, ending.status());
            assertEquals(List.of(), lines(engineCase, "GET /detail/"));
            String causes = ending.causes().toString();
            assertTrue(causes.contains("The login 'api' failed"), causes);
            assertFalse(CommonUtils.captureStackTrace(ending.failure()).contains(SECRET));
        }
    }

    // the shape of Maskinporten: a login that signs its body with the grant of an identity, then exchanges the token
    // for another, whose header the details carry
    @Test
    @Timeout(120)
    void thatALoginSignsItsBodyAndChainsItsRequests() throws Exception {
        TestCertificates.pemBundle(scanDir, SigningPinsTest.BUNDLE, TestCertificates.generate("dc-login"));
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir);
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(1, "120"));
                case "/exchange" -> Answer.text(200, "exchanged-" + request.header("Authorization"));
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}");
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run("""
                    specification SIGNED "a signed login" {
                      uses api 1, jq 1
                      topic "login"
                      source "https://source.test"
                      parameter clientId = "client-1"

                      identity grant jwt {
                        bundle   "test-certs"
                        issuer   "${clientId}"
                        audience "https://audience.example/"
                        scope    "read"
                        ttl      "30"
                      }

                      auth api {
                        post "https://source.test/token" {
                          body form sign grant as JWT_GRANT
                            "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}"
                          next grantToken = jq '.access_token'
                          expires after jq '.expires_in' seconds
                        }
                        get "https://source.test/exchange" {
                          header Authorization = "Bearer ${grantToken}"
                          next apiToken = body
                        }
                        header Authorization = "Bearer ${apiToken}"
                      }

                      get page "https://source.test/page" {
                        auth api
                        items jq '.items[]' key jq '.id' {
                          store item
                          call detail(id = jq '.id')
                        }
                      }

                      get detail(id) "https://source.test/detail/${id}" {
                        auth api
                        store detail
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<String> lines = engineCase.source().lines();
            assertEquals(List.of(TOKEN_LINE, "GET /exchange", "GET /page"), lines.subList(0, 3));
            assertEquals(5, lines.size(), lines::toString);
            Received token = lines(engineCase, TOKEN_LINE).getFirst();
            String assertion = token.bodyText().substring(token.bodyText().indexOf("assertion=") + 10);
            assertEquals(3, assertion.split("\\.").length, "the grant is a JWT: header, claims and signature");
            assertEquals("Bearer tok-1", lines(engineCase, "GET /exchange").getFirst().header("Authorization"));
            String expected = "Bearer exchanged-Bearer tok-1";
            assertEquals(expected, lines(engineCase, "GET /page").getFirst().header("Authorization"));
            lines(engineCase, "GET /detail/").forEach(detail -> assertEquals(expected, detail.header("Authorization")));
        }
    }

    // a request that names a login the specification does not have, and a login that reads a variable of a function,
    // are refused before anything is sent
    @Test
    @Timeout(60)
    void thatTheCheckRefusesAnUnknownLoginAndAVariableALoginCannotSee() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            PlanException unknown = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification UNKNOWN "an unknown login" {
                      uses api 1
                      topic "login"
                      source "https://source.test"

                      get page "https://source.test/page" {
                        auth missing
                        store page
                      }
                    }
                    """));
            assertTrue(unknown.diagnostics().toString().contains("check.unknown-auth"), unknown.diagnostics()::toString);

            PlanException unseen = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification UNSEEN "a login that reads a variable of a function" {
                      uses api 1, jq 1
                      topic "login"
                      source "https://source.test"

                      auth api {
                        post "https://source.test/token/${id}" {
                          next token = jq '.access_token'
                        }
                        header Authorization = "Bearer ${token}"
                      }

                      get page "https://source.test/page" {
                        items jq '.items[]' key jq '.id' {
                          call detail(id = jq '.id')
                        }
                      }

                      get detail(id) "https://source.test/detail/${id}" {
                        auth api
                        store detail
                      }
                    }
                    """));
            String diagnostics = unseen.diagnostics().toString();
            assertTrue(diagnostics.contains("variable.unset"), diagnostics);
            assertTrue(diagnostics.contains("auth api:requests[0]"), diagnostics);
            assertTrue(diagnostics.contains("a login sees the parameters of the specification"), diagnostics);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // the token reaches the source, but neither the health of the run, nor a manifest, nor a failure holds it: the
    // header a login gives is masked whatever its name
    @Test
    @Timeout(120)
    void thatTheValuesOfALoginReachNeitherTheHealthNorAManifest() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().health();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(7, "1200"));
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}]}");
                default -> Answer.json("{}");
            });

            EngineCase.Run run = engineCase.start(specification(""));
            Ending ending = run.awaitEnd();

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("Bearer tok-7", lines(engineCase, "GET /detail/").getFirst().header("X-Session"), "it is sent");
            String health = WorkerHealthPinTest.rendered(engineCase.health(run)).toString();
            assertFalse(health.contains("tok-7"), health);
            assertFalse(health.contains(SECRET), health);
            List<EngineCase.Message> messages = engineCase.messages("login");
            assertEquals(1, messages.size());
            for (String key : messages.getFirst().contents().keySet()) {
                String content = messages.getFirst().text(key);
                assertFalse(content.contains("tok-7"), () -> key + ": " + content);
            }
            assertTrue(messages.getFirst().contents().keySet().stream().anyMatch(key -> key.startsWith("manifest")),
                    messages.getFirst().contents().keySet()::toString);
        }
    }

    // a dry run runs no login: the page's request and the request of the call it tells name their login, and its
    // header is masked
    @Test
    @Timeout(60)
    void thatADryRunRunsNoLoginAndMasksItsHeaders() {
        String text = specification("").replace("  get page \"https://source.test/page\" {\n",
                "  get page \"https://source.test/page\" {\n    auth api\n");
        assertTrue(text.contains("    auth api\n    items"), text);

        DryRun.Result result = DryRun.run(TextModels.read(text), "page",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")),
                        "{\"items\": [{\"id\": \"9\"}]}".getBytes(StandardCharsets.UTF_8)), Map.of(),
                Map.of(), Map.of());

        assertNull(result.failure(), result.failure());
        assertEquals("api", result.request().auth());
        assertEquals(List.of("****"), result.request().headers().get("X-Session"));
        DryRun.SentRequest called = result.items().getFirst().calls().getFirst().request();
        assertEquals("https://source.test/detail/9", called.url());
        assertEquals("api", called.auth());
        assertEquals(List.of("****"), called.headers().get("X-Session"));
        String printed = DryRunPrinter.print(result);
        assertTrue(printed.contains("auth api (not run)"), printed);
        assertFalse(printed.contains(SECRET), printed);
    }
}
