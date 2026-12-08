package io.descoped.dc.samples.engine;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerSeams;
import io.descoped.dc.core.executor.WorkerSeams.Exchange;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.test.browser.ScriptedChromium;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.test.simulator.OAuthProvider.Client;
import io.descoped.dc.test.simulator.OAuthProvider.Received;
import io.descoped.dc.test.simulator.SimulatedSite;
import io.descoped.dc.test.simulator.SimulatedSite.Page;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A login of the authorization code grant: a person logs in at the issuer in the browser of a journey, dc pushes its
 * request (PAR), catches the issuer's redirect there, checks it and exchanges the code with the PKCE verifier, checks
 * the ID token, and reads the source with the token, renewing it with the refresh token it holds in memory. The issuer
 * is the simulated one of the tests ({@link OAuthProvider}, of HelseID's shape: a client key, DPoP with its nonce); the
 * browser is the scripted fetcher's, whose person approves at once ({@code scripted 1}), or the scripted Chromium,
 * which catches the redirect with the one pattern of {@code Fetch.enable}. What a caller sees: the stream, the requests
 * the issuer and the source got, what the browser was asked, and how the run ended.
 */
@ExtendWith(TestServerExtension.class)
@Timeout(120)
class JourneyOAuthTest {

    static final String SITE = "https://www.records.test";
    static final String TOPIC = "records";
    static final String CLIENT_ID = "dc-client";
    static final String KID = "dc-key-1";
    static final String KEY = "helse.key";
    static final String REDIRECT = "https://dc.records.test/callback";

    static final String RECORDS = """
            specification RECORDS "A person's records" {
              uses api 1, journey 1, auth 1, jq 1, scripted 1
              topic "records"
              source "https://www.records.test"
              auth person oauth {
                issuer "https://issuer.test"
                client id "dc-client"
                client key "helse.key"
                grant authorization code through login
                redirect "https://dc.records.test/callback"
                scope "openid records"
                level "level-high"
                bind dpop
              }

              journey login {
                fetch with scripted()
                wait for redirect up to 10s
                call records()
              }

              get records "/api/records" {
                auth person
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static final String APPROVE = "<html><body><button id=\"approve\">Approve</button></body></html>";
    static final byte[] ITEMS = "{\"items\": [{\"id\": \"r1\"}, {\"id\": \"r2\"}]}".getBytes(StandardCharsets.UTF_8);

    static KeyPair ec;

    @Inject
    TestServer testServer;

    @TempDir
    Path folder;

    @BeforeAll
    static void generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        ec = generator.generateKeyPair();
    }

    @BeforeEach
    void reset() {
        Simulator.site().reset();
        Simulator.oauth().reset();
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, ec.getPublic()));
        Simulator.oauth().helseId();
        Simulator.site().serve(SITE + "/api/records", Page.of("application/json", ITEMS));
    }

    @AfterEach
    void forget() {
        Simulator.oauth().reset();
    }

    // the run's configuration: an encrypted topic in memory, the site and the issuer behind the test server, the
    // client's key in a mounted folder bound to the issuer, and the issuer's origin allowed to the journey's browser
    private Map<String, String> configuration() throws IOException {
        Path secrets = folder.resolve("encryption.secrets");
        Files.writeString(secrets, "content.key=a-key-of-the-test\ncontent.salt=a-salt-of-the-test\n",
                StandardCharsets.UTF_8);
        Path mounted = Files.createDirectories(folder.resolve("mounted"));
        Files.writeString(mounted.resolve(KEY), new ECKey.Builder(Curve.P_256, (ECPublicKey) ec.getPublic())
                .privateKey((ECPrivateKey) ec.getPrivate()).keyID(KID).build().toJSONString(), StandardCharsets.UTF_8);
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("rawdata.encryption.secrets.provider", "safe-configuration");
        configuration.put("rawdata.encryption.secrets.property-resource-path", secrets.toString());
        configuration.put("rawdata.encryption.key", "content.key");
        configuration.put("rawdata.encryption.salt", "content.salt");
        configuration.put("data.collector.secrets.provider", "mounted");
        configuration.put("data.collector.secrets.mounted.directory", mounted.toString());
        configuration.put("data.collector.credentials." + KEY + ".issuers", OAuthProvider.ISSUER);
        configuration.put("data.collector.http.hostMapping", SimulatedSite.hostMapping(testServer, SITE) + ";"
                + OAuthProvider.hostMapping(testServer));
        configuration.put("data.collector.http.request.timeout.seconds", "5");
        configuration.put("data.collector.journey.allowed-origins", OAuthProvider.ISSUER);
        return configuration;
    }

    private static void run(String text, Map<String, String> configuration, ContentStore store) {
        Worker.newBuilder()
                .specification(ExampleSpecifications.read("records.dc", text))
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .readAhead(0)
                .build()
                .run();
    }

    private static List<String> positions(ContentStore store) throws InterruptedException {
        return StreamSnapshot.read(store, TOPIC).lines().filter(line -> line.startsWith("position "))
                .map(line -> line.substring("position ".length())).toList();
    }

    private static String messages(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append(cause.getMessage()).append(" | ");
        }
        return text.toString();
    }

    private static List<Received> requests(String line) {
        return Simulator.oauth().requests().stream().filter(request -> request.line().equals(line)).toList();
    }

    // a run that fails: the stream holds nothing, and its message has the text
    private void fails(String text, Map<String, String> configuration, String expected) throws Exception {
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            assertTrue(messages(failure).contains(expected), messages(failure));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(List.of(), Simulator.site().requests(), "the source is never read");
    }

    @Test
    void aPersonsLoginGivesTheTokenThatReadsTheSource() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            run(RECORDS, configuration, store);
            assertEquals(List.of("r1", "r2"), positions(store));
        }
        assertEquals(List.of(), Simulator.oauth().refusals());

        // the request pushed with the client's proof and a DPoP proof (sent again with the issuer's nonce), with a
        // state, a nonce, the PKCE challenge and the level; nothing of it in the browser
        List<Received> pushed = requests("POST /par");
        assertEquals(2, pushed.size(), "the first without the issuer's nonce");
        Map<String, String> asked = pushed.get(1).form();
        assertEquals(Set.of("response_type", "client_id", "redirect_uri", "state", "nonce", "code_challenge",
                "code_challenge_method", "acr_values", "scope", "client_assertion_type", "client_assertion"),
                asked.keySet());
        assertEquals("code", asked.get("response_type"));
        assertEquals(REDIRECT, asked.get("redirect_uri"));
        assertEquals("S256", asked.get("code_challenge_method"));
        assertEquals("level-high", asked.get("acr_values"));
        assertEquals(43, asked.get("state").length());
        assertTrue(pushed.get(1).header("DPoP") != null);

        // the code exchanged once, with the verifier and the redirect URI, and no scope
        List<Received> tokens = requests("POST /token");
        Map<String, String> exchanged = tokens.getLast().form();
        assertEquals("authorization_code", exchanged.get("grant_type"));
        assertEquals(REDIRECT, exchanged.get("redirect_uri"));
        assertEquals(43, exchanged.get("code_verifier").length());
        assertFalse(exchanged.containsKey("scope"));
        assertEquals(1, tokens.stream().filter(token -> "authorization_code".equals(token.form("grant_type")))
                .filter(token -> token.header("DPoP") != null).map(token -> token.form("code")).distinct().count());

        String authorization = Simulator.site().received().getFirst().header("authorization");
        assertTrue(authorization.startsWith("DPoP oauth-token-"), authorization);
    }

    // a source that answers 401 renews the token with the refresh token the run holds; without one the run ends, as
    // a person's login is never run again
    @Test
    void aTokenThatEndsIsRenewedWithTheRefreshTokenInMemoryAndNeverByAPersonAgain() throws Exception {
        Simulator.site().serve(SITE + "/api/records", Page.status(401), Page.of("application/json", ITEMS));
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            run(RECORDS, configuration, store);
            assertEquals(List.of("r1", "r2"), positions(store));
        }
        List<String> grants = requests("POST /token").stream().map(token -> token.form("grant_type")).distinct()
                .toList();
        assertEquals(List.of("authorization_code", "refresh_token"), grants);
        assertEquals(1, requests("POST /par").stream().map(request -> request.form("state")).distinct().count(),
                "the person logs in once");
        Files.list(folder.resolve("mounted")).forEach(file -> assertEquals(KEY, file.getFileName().toString(),
                "the refresh token is never written to the secrets provider"));

        Simulator.oauth().reset();
        reset();
        Simulator.oauth().refreshWithCode(false);
        Simulator.site().serve(SITE + "/api/records", Page.status(401), Page.of("application/json", ITEMS));
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(RECORDS, configuration,
                    store));
            assertTrue(messages(failure).contains("login.expired"), messages(failure));
        }
    }

    // the redirect is checked as RFC 9207 and OAuth require: of the issuer, with its iss, and with a code
    @Test
    void aRedirectOfAnotherIssuerWithoutItsIssOrWithAnErrorFails() throws Exception {
        Map<String, String> configuration = configuration();
        Map<UnaryOperator<String>, String> spoiled = new LinkedHashMap<>();
        spoiled.put(redirect -> redirect.replace("iss=https%3A%2F%2Fissuer.test", "iss=https%3A%2F%2Fother.test"),
                "is of another issuer (iss, RFC 9207)");
        spoiled.put(redirect -> redirect.replaceFirst("&iss=[^&]*", ""), "has no iss");
        spoiled.put(redirect -> redirect.replaceFirst("code=[^&]*", "error=access_denied"),
                "gave no code: access_denied");
        for (Map.Entry<UnaryOperator<String>, String> each : spoiled.entrySet()) {
            reset();
            Simulator.oauth().redirect(each.getKey());
            fails(RECORDS, configuration, each.getValue());
            assertEquals(List.of(), requests("POST /token").stream()
                    .filter(token -> "authorization_code".equals(token.form("grant_type"))).toList(),
                    "no code is exchanged");
        }
    }

    // a redirect with another state is not the request's: the browser never catches it, and the wait ends
    @Test
    void aRedirectWithAnotherStateIsNeverCaught() throws Exception {
        Simulator.oauth().redirect(redirect -> redirect.replaceFirst("state=[^&]*", "state=another"));
        fails(RECORDS.replace("up to 10s", "up to 1s"), configuration(), "journey.timeout");
        assertEquals(List.of(), requests("POST /token"));
    }

    // the ID token is checked as OpenID Connect requires: its nonce, its level, a signature by the issuer's key with
    // an algorithm of a public key
    @Test
    void anIdTokenThatFailsItsChecksFailsTheLogin() throws Exception {
        Map<String, String> configuration = configuration();
        Map<Runnable, String> spoiled = new LinkedHashMap<>();
        spoiled.put(() -> Simulator.oauth().idToken(claims -> {
            claims.put("nonce", "another");
            return claims;
        }), "(nonce)");
        spoiled.put(() -> Simulator.oauth().idToken(claims -> {
            claims.put("acr", "level-low");
            return claims;
        }), "(acr)");
        spoiled.put(() -> Simulator.oauth().idToken(claims -> {
            claims.put("aud", "another-client");
            return claims;
        }), "(aud)");
        spoiled.put(() -> Simulator.oauth().idTokenAlgorithm("HS256"), "an algorithm dc does not take");
        spoiled.put(() -> Simulator.oauth().idTokenAlgorithm("none"), "is not a signed JWT");
        for (Map.Entry<Runnable, String> each : spoiled.entrySet()) {
            reset();
            each.getKey().run();
            fails(RECORDS, configuration, each.getValue());
        }
    }

    // the arrays of dc's own that hold what the login sends and is given are wiped once used: the pushed request (its
    // state, nonce and PKCE challenge) and its answer, the request that exchanges the code with the verifier and its
    // answer (the tokens), and the request that renews the token with the refresh token the run holds and its answer.
    // The test holds the very requests and responses of the run, and reads their arrays again after it: the publisher
    // of a request's body copies the array anew for each subscriber, so it shows what the array holds now
    @Test
    void thePushedRequestTheExchangeOfTheCodeAndTheRenewalAreWiped() throws Exception {
        Simulator.site().serve(SITE + "/api/records", Page.status(401), Page.of("application/json", ITEMS));
        Map<String, String> configuration = configuration();
        WorkerSeams.Recording recording;
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            Worker.WorkerBuilder builder = Worker.newBuilder()
                    .specification(ExampleSpecifications.read("records.dc", RECORDS))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .readAhead(0);
            recording = WorkerSeams.record(builder);
            builder.build().run();
            assertEquals(List.of("r1", "r2"), positions(store));
        }
        assertEquals(List.of("authorization_code", "refresh_token"), requests("POST /token").stream()
                .map(token -> token.form("grant_type")).distinct().toList());
        List<Exchange> wiped = new ArrayList<>(recording.exchanges("/par"));
        wiped.addAll(recording.exchanges("/token"));
        assertTrue(wiped.size() >= 3, wiped::toString);
        for (Exchange exchange : wiped) {
            assertWiped(published(exchange.request()));
            assertWiped(exchange.response().body());
        }
        // an answer that holds no secret is as it came, so the zeros above are dc's
        assertEquals('{', recording.exchanges("/jwks").getFirst().response().body()[0]);
    }

    private static void assertWiped(byte[] bytes) {
        assertTrue(bytes.length > 0, "nothing was there to wipe");
        for (byte each : bytes) {
            assertEquals(0, each, "not wiped");
        }
    }

    // what the publisher of a request's body gives now
    private static byte[] published(Request request) throws Exception {
        HttpRequest.BodyPublisher publisher = ((HttpRequest) request.getDelegate()).bodyPublisher().orElseThrow();
        CompletableFuture<byte[]> done = new CompletableFuture<>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                byte[] part = new byte[buffer.remaining()];
                buffer.get(part);
                out.writeBytes(part);
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(out.toByteArray());
            }
        });
        return done.get(30, TimeUnit.SECONDS);
    }

    // the issuer's keys are read once again when none has the ID token's kid, as an issuer may have changed them; a
    // key that is not there the second time fails the login
    @Test
    void theIssuersKeysAreReadOnceAgainWhenNoneHasTheKid() throws Exception {
        Map<String, String> configuration = configuration();
        AtomicInteger served = new AtomicInteger();
        Simulator.oauth().jwks(keys -> served.getAndIncrement() == 0 ? new LinkedHashMap<>(Map.of("keys", List.of()))
                : keys);
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            run(RECORDS, configuration, store);
            assertEquals(List.of("r1", "r2"), positions(store));
        }
        assertEquals(2, requests("GET /jwks").size());

        reset();
        Simulator.oauth().jwks(_ -> new LinkedHashMap<>(Map.of("keys", List.of())));
        fails(RECORDS, configuration, "names no key of its issuer's jwks_uri");
        assertEquals(2, requests("GET /jwks").size(), "read once again, and no more");
    }

    // the browser may open the issuer's authorization endpoint only at an origin the operator allows: one it does not
    // is refused before the request is pushed, so the issuer is never asked
    @Test
    void anAuthorizationEndpointTheOperatorDoesNotAllowIsRefusedBeforeThePush() throws Exception {
        Map<String, String> configuration = configuration();
        configuration.put("data.collector.journey.allowed-origins", "https://elsewhere.test");
        fails(RECORDS, configuration, "journey.origin-not-allowed");
        assertEquals(List.of(), requests("POST /par"));
        assertEquals(List.of(), requests("POST /token"));
    }

    // in the scripted Chromium: the journey opens the issuer's authorization endpoint with the client id and the
    // request_uri alone, the person approves, and the navigation to the redirect is paused by the one pattern of
    // Fetch.enable and failed there: the browser never opens it
    @Test
    void theBrowserCatchesTheRedirectBeforeItLeavesIt() throws Exception {
        try (ScriptedChromium chromium = ScriptedChromium.start()) {
            chromium.route(OAuthProvider.ISSUER + OAuthProvider.AUTHORIZE, url -> ScriptedChromium.Page.of(
                    url.toString(), APPROVE).onClick("#approve", Simulator.oauth().authorize(url).orElseThrow()));
            Map<String, String> configuration = configuration();
            configuration.put("data.collector.browser.chromium.endpoints", chromium.endpoint().toString());
            configuration.put("data.collector.browser.chromium.egress-proxy", "http://egress.test:3128");
            String text = RECORDS.replace("scripted 1", "css 1, browser 1")
                    .replace("fetch with scripted()", "fetch with browser(engine = 'chromium')\n    click css"
                            + " '#approve'");
            try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
                run(text, configuration, store);
                assertEquals(List.of("r1", "r2"), positions(store));
            }
            assertEquals(1, chromium.opened().size(), chromium.opened()::toString);
            URI opened = URI.create(chromium.opened().getFirst());
            assertTrue(opened.toString().startsWith(OAuthProvider.ISSUER + OAuthProvider.AUTHORIZE));
            assertEquals(Set.of("client_id", "request_uri"), Arrays.stream(opened.getRawQuery().split("&"))
                    .map(pair -> pair.substring(0, pair.indexOf('='))).collect(Collectors.toSet()));
            assertEquals(1, chromium.caught().size());
            assertTrue(chromium.caught().getFirst().startsWith(REDIRECT + "?code="), chromium.caught()::toString);
            assertEquals(1, chromium.failed().size());
            assertTrue(chromium.failed().getFirst().endsWith("=Aborted"));
            assertEquals(Set.of("Fetch.enable"), chromium.commands().stream()
                    .filter(method -> method.endsWith(".enable")).collect(Collectors.toSet()));
            assertEquals(1, chromium.closes());
        }
        assertEquals(List.of(), Simulator.oauth().refusals());
    }
}
