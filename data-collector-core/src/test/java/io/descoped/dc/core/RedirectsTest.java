package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostState;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.testkit.log.CapturedLog;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * dc follows a redirect itself, one hop at a time (the client follows none): 301, 302, 303, 307 and 308 with a
 * Location, resolved against the URL of the hop; 303, and 301 or 302 after a post, become a get without the body, 307
 * and 308 keep the method and the body. Each hop takes a place at the gate of its own host. A hop carries only what
 * may go to its origin: the source's headers and a header that is secret by its name only to the request's own
 * origin, the login's session to the login's origins; what is left out is logged by name. A body that reads a secret
 * the hop's origin is not bound to fails the request before it is sent, and so do a loop, a hop past the most, a hop
 * from https to http, and a hop to an address dc must not reach (the address guard, with the case's resolver: no real
 * name is resolved), unless the operator allows it. The manifest keeps the URL asked for, with the final URL and the
 * count of hops. A dry run follows nothing, and tells the origin a saved redirect leads to.
 *
 * The scripted source answers for https://source.test, and for the origins a test routes to it under a path of their
 * own: /other/ is https://other.test.
 */
@ExtendWith(TestServerExtension.class)
class RedirectsTest {

    static final String TOPIC = "redirects";
    static final String OTHER = "https://other.test";
    static final String SECRET = "s3cr3t-value";
    static final ObjectMapper JSON = new ObjectMapper();

    // a request of the source whose items are stored; the blanks are the source's lines, the logins, and the request's
    // method, path and lines
    static final String SPECIFICATION = """
            specification REDIRECTS "redirects" {
              uses api 1, auth 1, jq 1
              topic "redirects"
              parameter p = "none"
              source "https://source.test" {
                %s
              }
              %s

              %s list "%s" {
                %s
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static final String LOGIN = """
            auth api {
                post "/token" {
                  next token = jq '.access_token'
                }
                header X-Session = "Bearer ${token}"
                %s
              }""";

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    static String text(String sourceLines, String logins, String method, String path, String requestLines) {
        return SPECIFICATION.formatted(sourceLines, logins, method, path, requestLines);
    }

    static Answer items() {
        return Answer.json("{\"items\": [{\"id\": \"1\"}]}");
    }

    static Answer redirect(int status) {
        return Answer.text(status, "");
    }

    // a case whose source answers as the script says, with the Location each path is given, https://other.test
    // routed to it under /other
    EngineCase engineCase(Function<Received, Answer> script, Map<String, String> locations) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().mapping(OTHER + "=" + Simulator.baseURL(testServer, ScriptedSource.NAME) + "/other");
        engineCase.source().script(request -> "/token".equals(request.path())
                ? Answer.json("{\"access_token\": \"tok-1\"}") : script.apply(request));
        engineCase.source().answerHeaders(request -> locations.containsKey(request.path())
                ? Map.of("Location", locations.get(request.path())) : Map.of());
        return engineCase;
    }

    static Received first(EngineCase engineCase, String path) {
        return engineCase.source().requests().stream().filter(request -> request.path().equals(path)).findFirst()
                .orElseThrow(() -> new AssertionError("no request to " + path + ": " + engineCase.source().lines()));
    }

    // the metadata of the manifest of the first message of the topic
    static JsonNode manifest(EngineCase engineCase) throws Exception {
        Message message = engineCase.messages(TOPIC).getFirst();
        return JSON.readTree(message.text("manifest.json")).get(0).get("metadata");
    }

    // a redirect to the source's origin is followed with everything the request has: the source's headers and the
    // login's; the manifest keeps the URL asked for, and gains the final URL and the count of hops
    @Test
    @Timeout(60)
    void thatARedirectToTheSameOriginIsFollowedWithEverythingTheRequestHas() throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(301)
                : "/moved".equals(request.path()) ? redirect(302) : items(), Map.of("/items",
                "/moved?x=1", "/moved", "https://source.test/landing"))) {
            Ending ending = engineCase.run(text("header x-source = \"the source\"", LOGIN.formatted(""), "get",
                    "/items", "auth api"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /token", "GET /items", "GET /moved?x=1", "GET /landing"),
                    engineCase.source().lines());
            Received landing = first(engineCase, "/landing");
            assertEquals("the source", landing.header("x-source"));
            assertEquals("Bearer tok-1", landing.header("X-Session"));
            JsonNode manifest = manifest(engineCase);
            assertEquals("https://source.test/items", manifest.get("url").asText());
            assertEquals("https://source.test/landing", manifest.get("final-url").asText());
            assertEquals(2, manifest.get("redirects").asInt());
        }
    }

    // a manifest of a request that followed no redirect has neither
    @Test
    @Timeout(60)
    void thatAManifestWithoutARedirectHasNoFinalUrl() throws Exception {
        try (EngineCase engineCase = engineCase(_ -> items(), Map.of())) {
            Ending ending = engineCase.run(text("", "", "get", "/items", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            JsonNode manifest = manifest(engineCase);
            assertFalse(manifest.has("final-url"), manifest::toString);
            assertFalse(manifest.has("redirects"), manifest::toString);
        }
    }

    // a download URL another origin signs, its signature in its path and in its query: while it lasts, it gives the
    // file to whoever holds it
    static final String SIGNED_PATH = "sig-in-the-path-7f3a";
    static final String SIGNED_QUERY = "sig-in-the-query-9c1d";
    static final String PRE_SIGNED = "/files/" + SIGNED_PATH + "/report.json?X-Amz-Expires=300&X-Amz-Signature="
            + SIGNED_QUERY;

    // whether a text holds the signature, in the path or the query
    static boolean signed(String text) {
        return text.contains(SIGNED_PATH) || text.contains(SIGNED_QUERY);
    }

    // a redirect to another origin, a pre-signed download, is stored and shown by its origin alone: the manifest's
    // final URL, the debug log of the response, and every other line dc logs, at every level
    @Test
    @Timeout(60)
    void thatAHopToAnotherOriginIsStoredAndShownByItsOriginAlone() throws Exception {
        try (CapturedLog log = CapturedLog.open("io.descoped.dc.core");
             EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302) : items(),
                     Map.of("/items", OTHER + PRE_SIGNED))) {
            engineCase.settings().debug();
            Ending ending = engineCase.run(text("", "", "get", "/items", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /items", "GET /other" + PRE_SIGNED), engineCase.source().lines(),
                    "the hop is sent as the Location says");
            JsonNode manifest = manifest(engineCase);
            assertEquals("https://source.test/items", manifest.get("url").asText());
            assertEquals(OTHER + "/****", manifest.get("final-url").asText());
            assertEquals(1, manifest.get("redirects").asInt());
            String stored = engineCase.messages(TOPIC).getFirst().text("manifest.json");
            assertFalse(signed(stored), stored);
            List<String> state = log.lines().stream().filter(line -> line.contains("State:")).toList();
            assertTrue(state.stream().anyMatch(line -> line.contains(OTHER + "/****")), state::toString);
            assertTrue(log.lines().stream().noneMatch(RedirectsTest::signed), log.lines()::toString);
        }
    }

    // a pre-signed download at another origin that refuses the request fails the run, which names its origin alone:
    // neither the causes, their stack trace nor a line of the log hold the signature
    @Test
    @Timeout(60)
    void thatAFailureAtAHopToAnotherOriginNamesItsOriginAlone() throws Exception {
        try (CapturedLog log = CapturedLog.open("io.descoped.dc.core");
             EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302)
                     : Answer.json(403, "{}"), Map.of("/items", OTHER + PRE_SIGNED))) {
            Ending ending = engineCase.run(text("", "", "get", "/items", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains(OTHER + "/**** [403]"), causes);
            assertFalse(signed(causes), causes);
            assertFalse(signed(CommonUtils.captureStackTrace(ending.failure())));
            assertTrue(log.lines().stream().noneMatch(RedirectsTest::signed), log.lines()::toString);
        }
    }

    // a redirect to the request's own origin is kept as it is, its path and its query
    @Test
    @Timeout(60)
    void thatAHopToTheSameOriginIsStoredAsItIs() throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302) : items(),
                Map.of("/items", "https://source.test" + PRE_SIGNED))) {
            Ending ending = engineCase.run(text("", "", "get", "/items", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("https://source.test" + PRE_SIGNED, manifest(engineCase).get("final-url").asText());
        }
    }

    // a 303, and a 301 or 302 after a post, become a get without the body; a 307 and a 308 keep the method and the body
    @ParameterizedTest
    @CsvSource({"303, GET", "301, GET", "302, GET", "307, POST", "308, POST"})
    @Timeout(60)
    void thatTheMethodAndTheBodyFollowTheStatus(int status, String method) throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/form".equals(request.path()) ? redirect(status)
                : items(), Map.of("/form", "/result"))) {
            Ending ending = engineCase.run(text("", "", "post", "/form", "body form \"a=1\""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /form", method + " /result"), engineCase.source().lines());
            Received result = first(engineCase, "/result");
            if ("POST".equals(method)) {
                assertEquals("a=1", result.bodyText());
                assertEquals("application/x-www-form-urlencoded", result.header("Content-Type"));
            } else {
                assertEquals("", result.bodyText());
                assertNull(result.header("Content-Type"));
            }
        }
    }

    // a hop to another origin carries neither the source's headers, a header secret by its name, nor the login's
    // session; one INFO line names what was left out and the origin, never a value. Each hop took a place at the gate
    // of its own host, and gave it back (EngineCase asserts it when it closes)
    @Test
    @Timeout(60)
    void thatAHopToAnotherOriginCarriesNoCredentialOfTheSource() throws Exception {
        try (CapturedLog log = CapturedLog.open("io.descoped.dc.core.engine");
             EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302) : items(),
                     Map.of("/items", OTHER + "/landing"))) {
            Ending ending = engineCase.run(text("header x-source = \"src-value\"", LOGIN.formatted(""), "get",
                    "/items", "auth api\n    header Authorization = \"Basic b3du\"\n    header x-own = \"mine\""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received landing = first(engineCase, "/other/landing");
            assertNull(landing.header("x-source"));
            assertNull(landing.header("X-Session"));
            assertNull(landing.header("Authorization"));
            assertEquals("mine", landing.header("x-own"), "a header of the request's own that is no secret goes");
            assertTrue(landing.header("User-Agent").startsWith("data-collector"), landing::toString);
            List<String> leftOut = log.lines().stream().filter(line -> line.contains("leaves out")).toList();
            assertEquals(1, leftOut.size(), log.lines()::toString);
            String line = leftOut.getFirst();
            assertTrue(line.contains(OTHER) && line.contains("x-source") && line.contains("the login api")
                    && line.contains("the header Authorization"), line);
            assertFalse(line.contains("tok-1") || line.contains("b3du") || line.contains("src-value"), line);
            assertEquals(List.of("other.test", "source.test"), HostLimiters.shared().hosts().stream()
                    .map(HostState::host).toList(), "each hop took a place at its own host");
        }
    }

    // a login whose for lists the hop's origin sends its session there; the source's headers stay at the source
    @Test
    @Timeout(60)
    void thatALoginForTheHopsOriginSendsItsSessionThere() throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(307) : items(),
                Map.of("/items", OTHER + "/landing"))) {
            Ending ending = engineCase.run(text("header x-source = \"the source\"",
                    LOGIN.formatted("for \"" + OTHER + "\""), "get", "/items", "auth api"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received landing = first(engineCase, "/other/landing");
            assertEquals("Bearer tok-1", landing.header("X-Session"));
            assertNull(landing.header("x-source"));
        }
    }

    // a 307 keeps the body, which reads a secret bound to the source's origin only: the request fails before the hop is
    // sent, naming the origin and never the value
    @Test
    @Timeout(60)
    void thatABodyWithASecretIsNotCarriedToAnOriginItIsNotBoundTo() throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/form".equals(request.path()) ? redirect(307) : items(),
                Map.of("/form", OTHER + "/form"))) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", EngineCase.ORIGIN);
            Ending ending = engineCase.run(text("", "", "post", "/form", "body form \"key=${secret}\"")
                    .replace("parameter p = \"none\"", "parameter secret = secret 'k'"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of("POST /form"), engineCase.source().lines());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("redirect.secret") && causes.contains(OTHER), causes);
            assertFalse(causes.contains(SECRET), causes);
        }
    }

    // a header line of the request's own that reads a secret goes to a hop's origin only when the secret is bound to it
    @ParameterizedTest
    @CsvSource({"true", "false"})
    @Timeout(60)
    void thatAHeaderWithASecretGoesToAHopsOriginItIsBoundTo(boolean bound) throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302) : items(),
                Map.of("/items", OTHER + "/landing"))) {
            String[] origins = bound ? new String[]{EngineCase.ORIGIN, OTHER} : new String[]{EngineCase.ORIGIN};
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", origins);
            Ending ending = engineCase.run(text("", "", "get", "/items", "header x-ident = \"${secret}\"")
                    .replace("parameter p = \"none\"", "parameter secret = secret 'k'"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(SECRET, first(engineCase, "/items").header("x-ident"));
            assertEquals(bound ? SECRET : null, first(engineCase, "/other/landing").header("x-ident"));
        }
    }

    // a header line of the request's own that holds a setting, which no binding says where it may go, stays at the
    // request's origin
    @Test
    @Timeout(60)
    void thatAHeaderThatHoldsASettingStaysAtTheRequestsOrigin() throws Exception {
        try (EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302) : items(),
                Map.of("/items", OTHER + "/landing"))) {
            engineCase.settings().configure("spec.conf", "conf-value");
            Ending ending = engineCase.run(text("", "", "get", "/items", "header x-conf = setting 'conf'"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("conf-value", first(engineCase, "/items").header("x-conf"));
            assertNull(first(engineCase, "/other/landing").header("x-conf"));
        }
    }

    // a login by requests keeps the cookies each hop of its own request is given: the hop after a Set-Cookie carries
    // it, and every request that uses the login carries the cookies of every hop
    @Test
    @Timeout(60)
    void thatALoginByRequestsKeepsTheCookiesOfEachHop() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> switch (request.path()) {
                case "/login" -> redirect(302);
                case "/login/done" -> Answer.json("{\"access_token\": \"tok-1\"}");
                default -> items();
            });
            engineCase.source().answerHeaders(request -> switch (request.path()) {
                case "/login" -> Map.of("Location", "/login/done", "Set-Cookie", "first=1; Path=/");
                case "/login/done" -> Map.of("Set-Cookie", "second=2; Path=/");
                default -> Map.of();
            });
            Ending ending = engineCase.run(text("", """
                    auth api {
                        post "/login" {
                          next token = jq '.access_token'
                        }
                        header X-Session = "Bearer ${token}"
                      }""", "get", "/items", "auth api"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /login", "GET /login/done", "GET /items"), engineCase.source().lines());
            assertEquals("first=1", first(engineCase, "/login/done").header("Cookie"));
            String cookie = first(engineCase, "/items").header("Cookie");
            assertTrue(cookie != null && cookie.contains("first=1") && cookie.contains("second=2"), cookie);
            assertEquals("Bearer tok-1", first(engineCase, "/items").header("X-Session"));
        }
    }

    // a 401 on a hop that carried the login's session renews the login, and the next attempt starts again at the
    // request's own URL
    @Test
    @Timeout(60)
    void thatA401OnAHopRenewsTheLoginAndStartsAgainAtTheFirstHop() throws Exception {
        AtomicInteger moved = new AtomicInteger();
        try (EngineCase engineCase = engineCase(request -> switch (request.path()) {
            case "/items" -> redirect(302);
            case "/moved" -> moved.incrementAndGet() == 1 ? Answer.text(401, "") : items();
            default -> items();
        }, Map.of("/items", "/moved"))) {
            Ending ending = engineCase.run(text("", LOGIN.formatted(""), "get", "/items", "auth api"));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("POST /token", "GET /items", "GET /moved", "POST /token", "GET /items",
                    "GET /moved"), engineCase.source().lines());
        }
    }

    // a redirect dc does not follow fails the request at once, with no other attempt, naming origins only: from
    // https to http, a loop, one past the most
    @ParameterizedTest
    @CsvSource({
            "http://source.test/plain, redirect.https-to-http, 1",
            "/items, redirect.loop, 1",
            "/next, redirect.too-many, 3"})
    @Timeout(60)
    void thatARedirectDcDoesNotFollowFailsTheRequest(String location, String code, int requests) throws Exception {
        try (EngineCase engineCase = engineCase(_ -> redirect(302), Map.of("/items", location, "/next",
                "/next/1", "/next/1", "/next/2", "/next/2", "/next/3"))) {
            engineCase.settings().configure("data.collector.http.redirects.max", "2");
            Ending ending = engineCase.run(text("", "", "get", "/items", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(requests, engineCase.source().lines().size(), engineCase.source().lines()::toString);
            String causes = ending.causes().toString();
            assertTrue(causes.contains(code), causes);
        }
    }

    // a hop to a host the text does not name whose address is private, or a metadata service's, is refused before it
    // is sent, naming the origin and the kind of address, never the address; the metadata service also when the text
    // names its host
    @ParameterizedTest
    @CsvSource({
            "https://intranet.test/x, '', a private address",
            "https://169.254.169.254/latest, '', metadata service",
            "https://[fd00:ec2::254]/latest, '', metadata service",
            "https://metadata.google.internal/computeMetadata, '', metadata service",
            "https://sneaky.test/x, '', metadata service",
            "https://sneaky.test/x, 'limits for \"https://sneaky.test\" {\n      at most 1 at once\n    }',"
                    + " metadata service"})
    @Timeout(60)
    void thatAHopToAnAddressDcMustNotReachIsRefused(String location, String sourceLines, String kind)
            throws Exception {
        try (EngineCase engineCase = engineCase(_ -> redirect(302), Map.of("/items", location))) {
            // the guard answers for these origins, not the test kit; the case's resolver gives their names
            engineCase.allowRealRequests();
            engineCase.settings().resolve("intranet.test", "10.1.2.3").resolve("sneaky.test", "169.254.169.254");
            Ending ending = engineCase.run(text(sourceLines, "", "get", "/items", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of("GET /items"), engineCase.source().lines());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("address.refused") && causes.contains(kind), causes);
            assertFalse(causes.contains("10.1.2.3"), causes);
        }
    }

    // the operator's allow list lets a deployment's private service be reached through a redirect: here the test
    // server on the loopback address, which is refused without it; a block of addresses or one address
    @ParameterizedTest
    @CsvSource({"'', FAILED", "127.0.0.0/8, COMPLETED", "'10.0.0.0/8, 127.0.0.1', COMPLETED"})
    @Timeout(60)
    void thatTheAllowListLetsAPrivateAddressPass(String allowed, WorkerStatus status) throws Exception {
        String landing = testServer.testURL(Simulator.CONTEXT_PATH + "/" + ScriptedSource.NAME + "/landing");
        try (EngineCase engineCase = engineCase(request -> "/items".equals(request.path()) ? redirect(302) : items(),
                Map.of("/items", landing))) {
            // the test server's host is an address, or localhost, which the case's resolver gives the loopback address
            engineCase.settings().route(testServer, "http://plain.test", ScriptedSource.NAME)
                    .resolve("localhost", "127.0.0.1")
                    .configure("data.collector.http.allowed-addresses", allowed);
            Ending ending = engineCase.run(text("", "", "get", "/items", "")
                    .replace("source \"https://source.test\"", "source \"http://plain.test\""));

            assertEquals(status, ending.status(), ending.causes()::toString);
            if (status == WorkerStatus.COMPLETED) {
                assertEquals(List.of("GET /items", "GET /landing"), engineCase.source().lines());
            } else {
                assertEquals(List.of("GET /items"), engineCase.source().lines());
                assertTrue(ending.causes().toString().contains("a loopback address"), ending.causes()::toString);
            }
        }
    }

    // a dry run sends nothing and follows nothing: a saved redirect is told by the origin it leads to, and its steps
    // do not run
    @Test
    @Timeout(60)
    void thatADryRunTellsASavedRedirect() {
        DryRun.Result result = DryRun.run(TextModels.read(text("", "", "get", "/items", "")), "list",
                new DryRun.SavedResponse(302, Map.of("Location", List.of(OTHER + "/landing?token=x")),
                        "".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(), Map.of());

        assertEquals(OTHER, result.redirect());
        assertTrue(result.failure().contains("redirect.dry-run"), result.failure());
        assertFalse(result.failure().contains("token=x"), result.failure());
        assertEquals(List.of(), result.items());
    }
}
