package io.descoped.dc.integration.engine;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import io.descoped.dc.core.executor.WorkerSeams;
import io.descoped.dc.core.executor.WorkerSeams.Exchange;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.fetch.browser.simulator.ScriptedChromium;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SimulatedSite.Page;
import io.descoped.dc.test.source.Sites;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.simulator.helseid.HelseIdIssuer;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.engine.CaseEngine;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.OAuthIssuer.Client;
import io.descoped.dc.testkit.simulator.OAuthIssuer.Received;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A login of the authorization code grant: a person logs in at the issuer in the browser of a journey, dc pushes its
 * request (PAR), catches the issuer's redirect there, checks it and exchanges the code with the PKCE verifier, checks
 * the ID token, and reads the source with the token, renewing it with the refresh token it holds in memory. The issuer
 * is one of HelseID's shape ({@link HelseIdIssuer}, on the test kit's {@link OAuthIssuer}: a client key, DPoP with
 * its nonce); the browser is the scripted fetcher's, whose person approves at once ({@code scripted 1}), or the
 * scripted Chromium, which catches the redirect with the one pattern of {@code Fetch.enable}. What a caller sees: the stream,
 * the requests the issuer and the source got, what the browser was asked, and how the run ended.
 */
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

    // the site, on a host of the test's own, closed after it
    final SimulatedSite site = new SimulatedSite();
    @AutoClose
    final SourceHost siteHost = Sites.serve(site);

    @TempDir
    Path folder;

    @BeforeAll
    static void generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        ec = generator.generateKeyPair();
    }

    // the issuer of a case, made anew for each
    OAuthIssuer oauth;

    // the issuer made anew and the site laid out from nothing, before each test and again where a test starts over
    @BeforeEach
    void reset() {
        site.reset();
        oauth = new HelseIdIssuer().client(Client.withKey(CLIENT_ID, KID, ec.getPublic()));
        site.page(SITE + "/api/records", Page.of("application/json", ITEMS));
    }

    // a case of the run: the site on the test's host and the issuer served by the case, a topic its
    // configuration says is encrypted, the client's key in a mounted folder bound to the issuer, the issuer's origin
    // allowed to the journey's browser, and the scripted browser's person approving at the issuer
    private SpecificationCase records() throws IOException {
        Path secrets = folder.resolve("encryption.secrets");
        Files.writeString(secrets, "content.key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=\n",
                StandardCharsets.UTF_8);
        Path mounted = Files.createDirectories(folder.resolve("mounted"));
        Files.writeString(mounted.resolve(KEY), new ECKey.Builder(Curve.P_256, (ECPublicKey) ec.getPublic())
                .privateKey((ECPrivateKey) ec.getPrivate()).keyID(KID).build().toJSONString(), StandardCharsets.UTF_8);
        String journal = "journey-oauth-" + UUID.randomUUID();
        ScriptedFetcher.journal(journal).issuer(oauth);
        return SpecificationCase.open()
                .map(Sites.mapping(siteHost, SITE))
                .serve(oauth)
                .configure(ScriptedFetcher.JOURNAL_KEY, journal)
                .configure("data.collector.content.rawdata.encryption.secrets.provider", "safe-configuration")
                .configure("data.collector.content.rawdata.encryption.secrets.property-resource-path", secrets.toString())
                .configure("data.collector.content.rawdata.encryption.keys", "content.key")
                .configure("data.collector.secrets.provider", "mounted")
                .configure("data.collector.secrets.mounted.directory", mounted.toString())
                .bindIssuers(KEY, oauth.issuer())
                .configure("data.collector.http.request-timeout", "PT5S")
                .configure("data.collector.journey.allowed-origins", oauth.origin())
                .readAhead(0);
    }

    private List<Received> requests(String line) {
        return oauth.requests().stream().filter(request -> request.line().equals(line)).toList();
    }

    // a run that fails: the stream holds nothing, and its message has the text
    private void fails(String text, String expected) throws Exception {
        try (SpecificationCase records = records()) {
            records.run(text).assertFailed(expected);
            assertEquals(List.of(), records.positions(TOPIC));
        }
        assertEquals(List.of(), site.requests(), "the source is never read");
    }

    @Test
    void aPersonsLoginGivesTheTokenThatReadsTheSource() throws Exception {
        try (SpecificationCase records = records()) {
            records.run(RECORDS).assertCompleted();
            assertEquals(List.of("r1", "r2"), records.positions(TOPIC));
        }
        assertEquals(List.of(), oauth.refusals());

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
        assertNotNull(pushed.get(1).header("DPoP"));

        // the code exchanged once, with the verifier and the redirect URI, and no scope
        List<Received> tokens = requests("POST /token");
        Map<String, String> exchanged = tokens.getLast().form();
        assertEquals("authorization_code", exchanged.get("grant_type"));
        assertEquals(REDIRECT, exchanged.get("redirect_uri"));
        assertEquals(43, exchanged.get("code_verifier").length());
        assertFalse(exchanged.containsKey("scope"));
        assertEquals(1, tokens.stream().filter(token -> "authorization_code".equals(token.form("grant_type")))
                .filter(token -> token.header("DPoP") != null).map(token -> token.form("code")).distinct().count());

        String authorization = site.received().getFirst().header("authorization");
        assertTrue(authorization.startsWith("DPoP access-token-"), authorization);
    }

    // a source that answers 401 renews the token with the refresh token the run holds; without one the run ends, as
    // a person's login is never run again
    @Test
    void aTokenThatEndsIsRenewedWithTheRefreshTokenInMemoryAndNeverByAPersonAgain() throws Exception {
        site.page(SITE + "/api/records", Page.status(401), Page.of("application/json", ITEMS));
        try (SpecificationCase records = records()) {
            records.run(RECORDS).assertCompleted();
            assertEquals(List.of("r1", "r2"), records.positions(TOPIC));
        }
        List<String> grants = requests("POST /token").stream().map(token -> token.form("grant_type")).distinct()
                .toList();
        assertEquals(List.of("authorization_code", "refresh_token"), grants);
        assertEquals(1, requests("POST /par").stream().map(request -> request.form("state")).distinct().count(),
                "the person logs in once");
        Files.list(folder.resolve("mounted")).forEach(file -> assertEquals(KEY, file.getFileName().toString(),
                "the refresh token is never written to the secrets provider"));

        reset();
        oauth.refreshWithCode(false);
        site.page(SITE + "/api/records", Page.status(401), Page.of("application/json", ITEMS));
        try (SpecificationCase records = records()) {
            records.run(RECORDS).assertFailed("login.expired");
        }
    }

    // the redirect is checked as RFC 9207 and OAuth require: of the issuer, with its iss, and with a code
    @Test
    void aRedirectOfAnotherIssuerWithoutItsIssOrWithAnErrorFails() throws Exception {
        Map<UnaryOperator<String>, String> spoiled = new LinkedHashMap<>();
        spoiled.put(redirect -> redirect.replace("iss=https%3A%2F%2Fissuer.test", "iss=https%3A%2F%2Fother.test"),
                "is of another issuer (iss, RFC 9207)");
        spoiled.put(redirect -> redirect.replaceFirst("&iss=[^&]*", ""), "has no iss");
        spoiled.put(redirect -> redirect.replaceFirst("code=[^&]*", "error=access_denied"),
                "returned no code: access_denied");
        for (Map.Entry<UnaryOperator<String>, String> each : spoiled.entrySet()) {
            reset();
            oauth.redirect(each.getKey());
            fails(RECORDS, each.getValue());
            assertEquals(List.of(), requests("POST /token").stream()
                    .filter(token -> "authorization_code".equals(token.form("grant_type"))).toList(),
                    "no code is exchanged");
        }
    }

    // a redirect with another state is not the request's: the browser never catches it, and the wait ends
    @Test
    void aRedirectWithAnotherStateIsNeverCaught() throws Exception {
        oauth.redirect(redirect -> redirect.replaceFirst("state=[^&]*", "state=another"));
        fails(RECORDS.replace("up to 10s", "up to 1s"), "journey.timeout");
        assertEquals(List.of(), requests("POST /token"));
    }

    // the ID token is checked as OpenID Connect requires: its nonce, its level, a signature by the issuer's key with
    // an algorithm of a public key
    @Test
    void anIdTokenThatFailsItsChecksFailsTheLogin() throws Exception {
        Map<Runnable, String> spoiled = new LinkedHashMap<>();
        spoiled.put(() -> oauth.idToken(claims -> {
            claims.put("nonce", "another");
            return claims;
        }), "(nonce)");
        spoiled.put(() -> oauth.idToken(claims -> {
            claims.put("acr", "level-low");
            return claims;
        }), "(acr)");
        spoiled.put(() -> oauth.idToken(claims -> {
            claims.put("aud", "another-client");
            return claims;
        }), "(aud)");
        spoiled.put(() -> oauth.idTokenAlgorithm("HS256"), "an algorithm dc does not accept");
        spoiled.put(() -> oauth.idTokenAlgorithm("none"), "is not a signed JWT");
        for (Map.Entry<Runnable, String> each : spoiled.entrySet()) {
            reset();
            each.getKey().run();
            fails(RECORDS, each.getValue());
        }
    }

    // the arrays of dc's own that hold what the login sends and is given are wiped once used: the pushed request (its
    // state, nonce and PKCE challenge) and its answer, the request that exchanges the code with the verifier and its
    // answer (the tokens), and the request that renews the token with the refresh token the run holds and its answer.
    // The test holds the very requests and responses of the run, and reads their arrays again after it: the publisher
    // of a request's body copies the array anew for each subscriber, so it shows what the array holds now
    @Test
    void thePushedRequestTheExchangeOfTheCodeAndTheRenewalAreWiped() throws Exception {
        site.page(SITE + "/api/records", Page.status(401), Page.of("application/json", ITEMS));
        AtomicReference<WorkerSeams.Recording> recorded = new AtomicReference<>();
        try (SpecificationCase records = records()) {
            CaseEngine.worker(records, builder -> recorded.set(WorkerSeams.recording(builder)));
            records.run(RECORDS).assertCompleted();
            assertEquals(List.of("r1", "r2"), records.positions(TOPIC));
        }
        WorkerSeams.Recording recording = recorded.get();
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
        AtomicInteger served = new AtomicInteger();
        oauth.jwks(keys -> served.getAndIncrement() == 0 ? new LinkedHashMap<>(Map.of("keys", List.of()))
                : keys);
        try (SpecificationCase records = records()) {
            records.run(RECORDS).assertCompleted();
            assertEquals(List.of("r1", "r2"), records.positions(TOPIC));
        }
        assertEquals(2, requests("GET /jwks").size());

        reset();
        oauth.jwks(_ -> new LinkedHashMap<>(Map.of("keys", List.of())));
        fails(RECORDS, "names no key of its issuer's jwks_uri");
        assertEquals(2, requests("GET /jwks").size(), "read once again, and no more");
    }

    // the browser may open the issuer's authorization endpoint only at an origin the operator allows: one it does not
    // is refused before the request is pushed, so the issuer is never asked
    @Test
    void anAuthorizationEndpointTheOperatorDoesNotAllowIsRefusedBeforeThePush() throws Exception {
        try (SpecificationCase records = records()) {
            records.configure("data.collector.journey.allowed-origins", "https://elsewhere.test");
            records.run(RECORDS).assertFailed("journey.origin-not-allowed");
        }
        assertEquals(List.of(), requests("POST /par"));
        assertEquals(List.of(), requests("POST /token"));
    }

    // an authorization endpoint at an origin the case does not map, though the operator allows it, is refused by the
    // case's destination check before the request is pushed: the test reaches no real issuer
    @Test
    void anAuthorizationEndpointTheCaseDoesNotMapIsRefusedBeforeThePush() throws Exception {
        oauth.metadata(metadata -> {
            metadata.put("authorization_endpoint", "https://login.elsewhere.test/authorize");
            return metadata;
        });
        try (SpecificationCase records = records()) {
            records.configure("data.collector.journey.allowed-origins", "https://login.elsewhere.test");
            records.run(RECORDS).assertFailed("address.refused: https://login.elsewhere.test may not be reached");
        }
        assertEquals(List.of(), requests("POST /par"));
        assertEquals(List.of(), requests("POST /token"));
    }

    // in the scripted Chromium: the journey opens the issuer's authorization endpoint with the client id and the
    // request_uri alone, the person approves, and the navigation to the redirect is paused by the one pattern of
    // Fetch.enable and failed there: the browser never opens it
    @Test
    void theBrowserCatchesTheRedirectBeforeItLeavesIt() throws Exception {
        try (ScriptedChromium chromium = ScriptedChromium.start()) {
            chromium.route(oauth.authorizationEndpoint(), url -> ScriptedChromium.Page.of(
                    url.toString(), APPROVE).onClick("#approve", oauth.authorize(url).orElseThrow()));
            String text = RECORDS.replace("scripted 1", "css 1, browser 1")
                    .replace("fetch with scripted()", "fetch with browser(engine = 'chromium')\n    click css"
                            + " '#approve'");
            try (SpecificationCase records = records()) {
                records.configure("data.collector.browser.chromium.endpoints", chromium.endpoint().toString())
                        .configure("data.collector.browser.chromium.egress-proxy", "http://egress.test:3128");
                records.run(text).assertCompleted();
                assertEquals(List.of("r1", "r2"), records.positions(TOPIC));
            }
            assertEquals(1, chromium.opened().size(), chromium.opened()::toString);
            URI opened = URI.create(chromium.opened().getFirst());
            assertTrue(opened.toString().startsWith(oauth.authorizationEndpoint()));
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
        assertEquals(List.of(), oauth.refusals());
    }
}
