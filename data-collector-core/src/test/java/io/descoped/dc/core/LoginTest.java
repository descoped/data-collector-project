package io.descoped.dc.core;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.closed.TestCertificates;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.closed.ClosedSources;
import io.descoped.dc.test.closed.MaskinportenSimulator;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A declared login (auth 1), written as text and run against the scripted source: it runs before the first request
 * that uses it, once for many requests at once; it runs again on a 401, when its headers expire, and before, when less
 * of their time is left than the margin; a login that fails fails the run; its values never reach the health, a
 * failure, a manifest or a dry run's answer. An oauth login gets its token from the simulated Maskinporten, and a login
 * by requests may use it; logins that use each other in a ring are refused.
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
              uses api 1, auth 1, jq 1, xpath 1, regex 1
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

    // an oauth login of the JWT bearer kind at the simulated Maskinporten, and a login by requests that uses it
    static final String OAUTH = """
            specification OAUTH "an oauth login and a login that uses it" {
              uses api 1, auth 1, jq 1
              topic "login"
              source "https://source.test"
              parameter clientId = "client-1"

              auth maskinporten oauth {
                issuer "https://test.maskinporten.no/"
                client id "${clientId}"
                client certificate "test-certs"
                grant jwt bearer
                scope "read"
                resource "https://source.test/"
              }

              auth api {
                get "https://source.test/exchange" {
                  auth maskinporten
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

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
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

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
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

            assertEquals(WorkerStatus.FAILED, ending.status());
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

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /page", TOKEN_LINE, "GET /detail/1", TOKEN_LINE, "GET /detail/2", TOKEN_LINE,
                    "GET /detail/3"), engineCase.source().lines());
            assertEquals(List.of("Bearer tok-1", "Bearer tok-2", "Bearer tok-3"), lines(engineCase, "GET /detail/")
                    .stream().map(detail -> detail.header("X-Session")).toList());
        }
    }

    // headers are renewed a tenth of their time before they end, so that no request goes out with a token that ends on
    // the way: a token of 3 seconds is renewed after 2.7, and the second detail, sent 2.8 seconds after the first
    // login, runs the login again, though its token has not yet ended
    @Test
    @Timeout(120)
    void thatALoginIsRenewedBeforeItsHeadersEnd() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.worker.threads", "1");
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json(tokenAnswer(logins.incrementAndGet(), "3"));
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}");
                case "/detail/1" -> Answer.json("{}").after(Duration.ofMillis(2800));
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(specification("expires after jq '.expires_in' seconds"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /page", TOKEN_LINE, "GET /detail/1", TOKEN_LINE, "GET /detail/2"),
                    engineCase.source().lines());
            assertEquals(List.of("Bearer tok-1", "Bearer tok-2"), lines(engineCase, "GET /detail/").stream()
                    .map(detail -> detail.header("X-Session")).toList());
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

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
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

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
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

            assertEquals(WorkerStatus.FAILED, ending.status());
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

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of(), lines(engineCase, "GET /detail/"));
            String causes = ending.causes().toString();
            assertTrue(causes.contains("The login 'api' failed"), causes);
            assertFalse(CommonUtils.captureStackTrace(ending.failure()).contains(SECRET));
        }
    }

    // the shape of Maskinporten and Altinn: an oauth login gets its token from the simulated Maskinporten, which reads
    // the grant as Digdir documents it, and a login by requests exchanges it for another, whose header the page and the
    // details carry
    @Test
    @Timeout(120)
    void thatAnOAuthLoginGetsItsTokenAndALoginThatUsesItExchangesIt() throws Exception {
        TestCertificates.pemBundle(scanDir, SigningPinsTest.BUNDLE, TestCertificates.generate("dc-login"));
        ClosedSources.maskinporten().reset();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).maskinporten(testServer)
                    .bind(SigningPinsTest.BUNDLE, "https://test.maskinporten.no/");
            engineCase.source().script(request -> switch (request.path()) {
                case "/exchange" -> Answer.text(200, "exchanged-" + request.header("Authorization"));
                case "/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}");
                default -> Answer.json("{}");
            });

            Ending ending = engineCase.run(OAUTH);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of(), ClosedSources.maskinporten().refusals());
            assertEquals(1, ClosedSources.maskinporten().grants().size());
            MaskinportenSimulator.Grant grant = ClosedSources.maskinporten().grants().getFirst();
            assertEquals(Set.of("aud", "iss", "iat", "exp", "jti", "scope", "resource"), grant.claims().keySet());
            assertEquals("https://test.maskinporten.no/", grant.claims().get("aud"));
            assertEquals("client-1", grant.claims().get("iss"));
            assertEquals("read", grant.claims().get("scope"));
            assertEquals("https://source.test/", grant.claims().get("resource"));
            assertEquals(60L, ((Number) grant.claims().get("exp")).longValue()
                    - ((Number) grant.claims().get("iat")).longValue());
            assertEquals("RS256", grant.header().get("alg"));
            List<String> lines = engineCase.source().lines();
            assertEquals(List.of("GET /exchange", "GET /page"), lines.subList(0, 2));
            assertEquals(4, lines.size(), lines::toString);
            String bearer = lines(engineCase, "GET /exchange").getFirst().header("Authorization");
            assertEquals(Optional.of("read"), ClosedSources.maskinporten().scopeOf(bearer));
            String expected = "Bearer exchanged-" + bearer;
            assertEquals(expected, lines(engineCase, "GET /page").getFirst().header("Authorization"));
            lines(engineCase, "GET /detail/").forEach(detail -> assertEquals(expected, detail.header("Authorization")));
        }
    }

    // the issuer's metadata must name the issuer the text gives, exactly: a login whose issuer is written without its
    // trailing slash is refused by its metadata, and the run fails before a grant is sent
    @Test
    @Timeout(120)
    void thatAnIssuerTheMetadataDoesNotNameFailsTheLogin() throws Exception {
        TestCertificates.pemBundle(scanDir, SigningPinsTest.BUNDLE, TestCertificates.generate("dc-login"));
        ClosedSources.maskinporten().reset();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).maskinporten(testServer)
                    .bind(SigningPinsTest.BUNDLE, "https://test.maskinporten.no/",
                            "https://test.maskinporten.no");
            engineCase.source().script(request -> Answer.json("{}"));

            Ending ending = engineCase.run(OAUTH.replace("issuer \"https://test.maskinporten.no/\"",
                    "issuer \"https://test.maskinporten.no\""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("names another issuer"), causes);
            assertEquals(List.of(), ClosedSources.maskinporten().grants());
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // logins that use each other in a ring are refused before anything is sent
    @Test
    @Timeout(60)
    void thatLoginsThatUseEachOtherInARingAreRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            PlanException ring = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification RING "logins in a ring" {
                      uses api 1, auth 1
                      topic "login"
                      source "https://source.test"

                      auth a {
                        get "https://source.test/a" {
                          auth b
                        }
                        header X-A = "a"
                      }

                      auth b {
                        get "https://source.test/b" {
                          auth a
                        }
                        header X-B = "b"
                      }

                      get page "https://source.test/page" {
                        auth a
                      }
                    }
                    """));
            assertTrue(ring.diagnostics().toString().contains("auth.cycle"), ring.diagnostics()::toString);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a text with a login whose uses line does not name auth is refused, and so is one whose login by requests, which
    // takes the request words of api, does not name api; a model with a login and no auth in its uses is refused by
    // the check
    @Test
    void thatALoginWithoutAuthOrApiOnTheUsesLineIsRefused() {
        String noAuth = specification("").replace("uses api 1, auth 1,", "uses api 1,");
        String diagnostics = SpecificationReader.read("test.dc", noAuth).diagnostics().toString();
        assertTrue(diagnostics.contains("spec.not-in-uses"), diagnostics);
        assertTrue(diagnostics.contains("the feature auth"), diagnostics);
        String noApi = specification("").replace("uses api 1, auth 1,", "uses auth 1,");
        diagnostics = SpecificationReader.read("test.dc", noApi).diagnostics().toString();
        assertTrue(diagnostics.contains("spec.not-in-uses"), diagnostics);
        assertTrue(diagnostics.contains("the feature api"), diagnostics);

        Specification model = TextModels.read(specification(""));
        Map<String, FeatureVersion> uses = new LinkedHashMap<>(model.uses());
        uses.remove("auth");
        Specification withoutAuth = new Specification(model.id(), model.name(), uses, model.topic(),
                model.parameters(), model.source(), model.logins(), model.functions(), model.start());
        List<Diagnostic> checked = SpecificationCheck.of(withoutAuth).diagnostics();
        assertEquals(List.of("spec.not-in-uses"), checked.stream().map(Diagnostic::code).toList());
        assertTrue(checked.getFirst().message().contains("does not name auth"), checked.getFirst().message());
    }

    // a request that names a login the specification does not have, and a login that reads a variable of a function,
    // are refused before anything is sent
    @Test
    @Timeout(60)
    void thatTheCheckRefusesAnUnknownLoginAndAVariableALoginCannotSee() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            PlanException unknown = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification UNKNOWN "an unknown login" {
                      uses api 1, auth 1
                      topic "login"
                      source "https://source.test"

                      get page "https://source.test/page" {
                        auth missing
                      }
                    }
                    """));
            assertTrue(unknown.diagnostics().toString().contains("check.unknown-auth"), unknown.diagnostics()::toString);

            PlanException unseen = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification UNSEEN "a login that reads a variable of a function" {
                      uses api 1, auth 1, jq 1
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

            Run run = engineCase.start(specification(""));
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("Bearer tok-7", lines(engineCase, "GET /detail/").getFirst().header("X-Session"), "it is sent");
            String health = WorkerHealthPinTest.rendered(engineCase.health(run)).toString();
            assertFalse(health.contains("tok-7"), health);
            assertFalse(health.contains(SECRET), health);
            List<Message> messages = engineCase.messages("login");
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

    // a login by requests whose own answers set cookies: the session cookie for the whole origin, a cookie for the
    // path /api; each runs for a time, which the source gives
    static final String COOKIES = """
            specification COOKIES "a login by requests that keeps its cookies" {
              uses api 1, auth 1, jq 1
              topic "cookies"
              source "https://source.test"

              auth web {
                post "https://source.test/login" {
                  body form "user=u"
                  next first = body
                }
                get "https://source.test/login/check" {
                  next second = body
                }
                header X-Web = "${second}"
              }

              get page "https://source.test/api/page" {
                auth web
                items jq '.items[]' key jq '.id' {
                  store item
                  call detail(id = jq '.id')
                }
              }

              get detail(id) "https://source.test/detail/${id}" {
                auth web
                store detail
              }
            }
            """;

    // the cookies of a login by requests go with its later requests and with the requests that use it, each where
    // its path allows: the session cookie to every path of the origin, the cookie of /api to /api alone; the source
    // never sees a cookie it did not set, and the cookies never reach the stream
    @Test
    @Timeout(120)
    void thatTheCookiesOfALoginGoWhereTheirPathsAllow() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/login" -> Answer.text(200, "one");
                case "/login/check" -> Answer.text(200, "two");
                case "/api/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}");
                default -> Answer.json("{}");
            });
            engineCase.source().answerHeaders(request -> switch (request.path()) {
                case "/login" -> Map.of("Set-Cookie", "session=s1; Path=/; Max-Age=600; HttpOnly");
                case "/login/check" -> Map.of("Set-Cookie", "api=a1; Path=/api; Secure");
                default -> Map.of();
            });

            Ending ending = engineCase.run(COOKIES);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertNull(lines(engineCase, "POST /login").getFirst().header("Cookie"));
            assertEquals("session=s1", lines(engineCase, "GET /login/check").getFirst().header("Cookie"));
            assertEquals("api=a1; session=s1", lines(engineCase, "GET /api/page").getFirst().header("Cookie"));
            List<Received> details = lines(engineCase, "GET /detail/");
            assertEquals(2, details.size());
            details.forEach(detail -> assertEquals("session=s1", detail.header("Cookie"), detail::toString));
            for (Message message : engineCase.messages("cookies")) {
                message.contents().values().forEach(content -> assertFalse(new String(content,
                        StandardCharsets.UTF_8).contains("s1"), message::toString));
            }
        }
    }

    // a cookie that ends ends the login's session: a request after its end runs the login again, and carries the
    // new cookie
    @Test
    @Timeout(120)
    void thatACookieThatEndsRenewsTheLogin() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/login" -> {
                    logins.incrementAndGet();
                    yield Answer.text(200, "one");
                }
                case "/login/check" -> Answer.text(200, "two");
                case "/api/page" -> Answer.json("{\"items\": [{\"id\": \"1\"}]}").after(Duration.ofMillis(1500));
                default -> Answer.json("{}");
            });
            engineCase.source().answerHeaders(request -> request.path().equals("/login")
                    ? Map.of("Set-Cookie", "session=s" + logins.get() + "; Path=/; Max-Age=1") : Map.of());

            Ending ending = engineCase.run(COOKIES);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(2, lines(engineCase, "POST /login").size(), engineCase.source().lines()::toString);
            assertEquals("session=s1", lines(engineCase, "GET /api/page").getFirst().header("Cookie"));
            assertEquals("session=s2", lines(engineCase, "GET /detail/").getFirst().header("Cookie"));
        }
    }
}
