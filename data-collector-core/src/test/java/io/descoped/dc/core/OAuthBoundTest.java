package io.descoped.dc.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import io.descoped.dc.api.plan.AuthCodes;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.closed.TestCertificates;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.testkit.log.CapturedLog;
import io.descoped.dc.test.closed.HelseIdShape;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.test.simulator.OAuthProvider.Client;
import io.descoped.dc.test.simulator.OAuthProvider.Received;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The oauth login's bound and renewed tokens (auth 1, row A2b) against the scripted OAuth provider, which checks what a
 * real issuer checks: the refresh token grant with rotation, the rotated refresh token written back before the new
 * access token is used, a failed write failing the run, a provider that cannot write and a second task on one refresh
 * token refused before anything is sent; DPoP with and without the nonces of the token endpoint and of a resource, a
 * new proof for every attempt, a Bearer token refused under bind dpop, the proof kept out of the logs and a dry run's
 * answer; certificate-bound tokens at the issuer's mTLS alias, used at a resource on TLS; profile fapi 2, its
 * refusals before and at the start of the run, and the pass of HelseID's shape; and the warning of an issuer's clock.
 */
@ExtendWith(TestServerExtension.class)
class OAuthBoundTest {

    static final String CLIENT_ID = "client-1";
    static final String CLIENT_SECRET = "s3cr3t-client-pw";
    static final String REFRESH = "refresh-token";
    static final String FIRST_REFRESH = "refresh-first-0";
    static final String TOKEN = "POST /token";
    static final String KEY = "client-key";
    static final String KID = "key-1";
    static final ObjectMapper JSON = new ObjectMapper();

    // one oauth login, of a client line, a grant and the lines after the scope, which the page uses
    static final String SPECIFICATION = """
            specification BOUND "a bound oauth login" {
              uses api 1, auth 1
              topic "bound"
              source "%s"%s

              auth provider oauth {
                issuer "https://issuer.test"
                client id "client-1"
                %s
                grant %s
                scope "read"
                %s
              }

              get page "%s" {
                auth provider
              }
            }
            """;

    static TestCertificates.Material material;
    static KeyPair ec;

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-oauth-bound");
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        ec = generator.generateKeyPair();
    }

    @BeforeEach
    void reset() {
        Simulator.oauth().reset();
    }

    static String specification(String client, String grant, String lines) {
        return specification("https://source.test", "", client, grant, lines, "https://source.test/page?from=1");
    }

    static String specification(String source, String sourceBlock, String client, String grant, String lines,
                                String page) {
        return SPECIFICATION.formatted(source, sourceBlock, client, grant, lines, page);
    }

    static String refreshSpecification(String lines) {
        return specification("client secret \"client-pw\"", "refresh token \"" + REFRESH + "\"", lines);
    }

    // a case whose issuer is the provider and whose source answers every request
    EngineCase oauthCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().oauth(testServer);
        engineCase.source().script(_ -> Answer.json("{}"));
        return engineCase;
    }

    // the client secret and the refresh token in a safe-configuration file, each bound to the issuer
    void refreshSecrets(EngineCase engineCase) {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().refreshToken(CLIENT_ID, FIRST_REFRESH);
        engineCase.settings().bind("client-pw", OAuthProvider.ISSUER).bind(REFRESH, OAuthProvider.ISSUER)
                .secrets(directory, Map.of("client-pw", CLIENT_SECRET, REFRESH, FIRST_REFRESH));
    }

    String secretsFile() throws Exception {
        return Files.readString(directory.resolve("dc.secrets"), StandardCharsets.UTF_8);
    }

    static String ecJwk() {
        return new ECKey.Builder(Curve.P_256, (ECPublicKey) ec.getPublic()).privateKey((ECPrivateKey) ec.getPrivate())
                .keyID(KID).build().toJSONString();
    }

    static Map<String, Object> decoded(String jwt, int part) {
        try {
            return JSON.readValue(Base64.getUrlDecoder().decode(jwt.split("\\.")[part]), new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static List<Received> tokenRequests() {
        return Simulator.oauth().requests().stream().filter(request -> request.line().equals(TOKEN)).toList();
    }

    static void assertCompleted(Ending ending) {
        assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        assertEquals(List.of(), Simulator.oauth().refusals());
    }

    // the refresh token grant: the client proves itself as for client credentials, the issuer rotates the refresh
    // token, and dc writes the new one to the secrets provider before the new access token goes to the source; a second
    // run renews with the rotated one, so the issuer never sees a refresh token twice
    @Test
    @Timeout(120)
    void thatARotatedRefreshTokenIsWrittenBackBeforeTheNewAccessTokenIsUsed() throws Exception {
        try (EngineCase engineCase = oauthCase()) {
            refreshSecrets(engineCase);
            List<String> heldAtThePage = new CopyOnWriteArrayList<>();
            engineCase.source().script(_ -> {
                try {
                    heldAtThePage.add(secretsFile());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return Answer.json("{}");
            });

            assertCompleted(engineCase.run(refreshSpecification("")));

            Received token = tokenRequests().getFirst();
            assertTrue(token.header("Authorization").startsWith("Basic "), token::toString);
            assertEquals(Map.of("grant_type", "refresh_token", "refresh_token", FIRST_REFRESH, "scope", "read"),
                    token.form());
            assertEquals(1, heldAtThePage.size());
            assertFalse(heldAtThePage.getFirst().contains(FIRST_REFRESH), "written before the page");
            assertTrue(heldAtThePage.getFirst().contains(REFRESH + "=refresh-"), heldAtThePage::toString);

            assertCompleted(engineCase.run(refreshSpecification("")));

            List<Received> tokens = tokenRequests();
            assertEquals(2, tokens.size());
            String second = tokens.get(1).form("refresh_token");
            assertNotEquals(FIRST_REFRESH, second);
            assertFalse(Simulator.oauth().revoked(second));
            assertTrue(secretsFile().contains(REFRESH + "="), "the file still holds the secret");
            assertFalse(secretsFile().contains(second), "rotated again");
        }
    }

    // a rotated refresh token that cannot be written (safe-configuration holds no line break) fails the run: the
    // message says the vault holds a used refresh token, the new access token goes nowhere, and no value is shown
    @Test
    @Timeout(120)
    void thatAFailedWriteBackFailsTheRunWithoutTheValue() throws Exception {
        Simulator.oauth().nextRefreshToken("rotated-secret\nsecond-line");
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = oauthCase()) {
            refreshSecrets(engineCase);

            Ending ending = engineCase.run(refreshSpecification(""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("holds a used refresh token"), causes);
            assertTrue(causes.contains("the new access token is not used"), causes);
            assertEquals(List.of(), engineCase.source().requests());
            String trace = CommonUtils.captureStackTrace(ending.failure());
            for (String value : List.of("rotated-secret", FIRST_REFRESH, CLIENT_SECRET)) {
                assertFalse(trace.contains(value), value);
                log.lines().forEach(line -> assertFalse(line.contains(value), line));
            }
        }
    }

    // a secrets provider that cannot write (mounted) refuses a login with the refresh token grant before anything is
    // sent, not even to the metadata
    @Test
    @Timeout(120)
    void thatAProviderThatCannotWriteIsRefusedBeforeTheRun() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Path mounted = Files.createDirectory(directory.resolve("mounted"));
        Files.writeString(mounted.resolve("client-pw"), CLIENT_SECRET);
        Files.writeString(mounted.resolve(REFRESH), FIRST_REFRESH);
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER).bind(REFRESH, OAuthProvider.ISSUER)
                    .configure("data.collector.secrets.provider", "mounted")
                    .configure("data.collector.secrets.mounted.directory", mounted.toString());

            Ending ending = engineCase.run(refreshSpecification(""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("must be written back when the issuer rotates it"), causes);
            assertTrue(causes.contains("cannot write the secret '" + REFRESH + "'"), causes);
            assertEquals(List.of(), Simulator.oauth().requests());
            assertEquals(List.of(), engineCase.source().requests());
        }
    }

    // a refresh token that is not bound to the issuer is refused as a client credential is
    @Test
    @Timeout(120)
    void thatARefreshTokenNotBoundToTheIssuerIsRefused() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET, REFRESH, FIRST_REFRESH));

            Ending ending = engineCase.run(refreshSpecification(""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("its refresh token '" + REFRESH
                    + "' is not bound to its issuer"), ending.causes()::toString);
            assertEquals(List.of(), Simulator.oauth().requests());
        }
    }

    // the issuer rotates the refresh token and its answer then fails the login (a Bearer token under bind dpop, a blank
    // access_token): the new refresh token is written first all the same, the access token goes nowhere, and the next
    // run renews with the new one, which the issuer takes without seeing a reuse
    @Test
    @Timeout(120)
    void thatARotatedRefreshTokenIsWrittenWhenTheRestOfTheAnswerFailsTheLogin() throws Exception {
        Simulator.oauth().tokenType("Bearer");
        try (EngineCase engineCase = oauthCase()) {
            refreshSecrets(engineCase);

            Ending ending = engineCase.run(refreshSpecification("bind dpop"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("is not a DPoP token"), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().requests());
            assertFalse(secretsFile().contains(FIRST_REFRESH), "the rotated one is written");

            Simulator.oauth().tokenType(null);
            assertCompleted(engineCase.run(refreshSpecification("bind dpop")));
            assertNotEquals(FIRST_REFRESH, tokenRequests().get(1).form("refresh_token"));
        }

        Simulator.oauth().reset();
        Simulator.oauth().refreshToken(CLIENT_ID, "refresh-given-1");
        AtomicInteger answers = new AtomicInteger();
        Simulator.oauth().script(request -> request.line().equals(TOKEN) && answers.incrementAndGet() == 1
                ? OAuthProvider.Answer.json(200, "{\"access_token\": \" \", \"token_type\": \"Bearer\","
                + " \"refresh_token\": \"refresh-given-1\"}") : null);
        try (EngineCase engineCase = oauthCase()) {
            refreshSecrets(engineCase);

            Ending ending = engineCase.run(refreshSpecification(""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("has no access_token"), ending.causes()::toString);
            assertTrue(secretsFile().contains(REFRESH + "=refresh-given-1"), "written before the access token's check");

            assertCompleted(engineCase.run(refreshSpecification("")));
            assertEquals("refresh-given-1", tokenRequests().get(1).form("refresh_token"));
            assertFalse(Simulator.oauth().revoked("refresh-given-1"));
        }
    }

    // a refresh grant is tried again only after a 429 or a 503, which a server gives before it processes a request;
    // another 5xx fails the login, as the issuer may have used the refresh token, and so does a Retry-After longer than
    // a renewal may wait; the message names the secret, never a value
    @Test
    @Timeout(120)
    void thatARefreshGrantIsTriedAgainOnlyAfterA429OrA503() throws Exception {
        for (int status : List.of(503, 429)) {
            Simulator.oauth().reset();
            AtomicInteger answers = new AtomicInteger();
            Simulator.oauth().script(request -> request.line().equals(TOKEN) && answers.incrementAndGet() == 1
                    ? OAuthProvider.Answer.json(status, "{}") : null);
            try (EngineCase engineCase = oauthCase()) {
                refreshSecrets(engineCase);

                assertCompleted(engineCase.run(refreshSpecification("")));
                assertEquals(2, tokenRequests().size(), () -> "tried again after " + status);
            }
        }

        for (OAuthProvider.Answer refusal : List.of(OAuthProvider.Answer.json(500, "{}"),
                OAuthProvider.Answer.json(502, "{}"),
                new OAuthProvider.Answer(503, Map.of("Content-Type", "application/json", "Retry-After", "60"), "{}"))) {
            Simulator.oauth().reset();
            Simulator.oauth().script(request -> request.line().equals(TOKEN) ? refusal : null);
            try (EngineCase engineCase = oauthCase()) {
                refreshSecrets(engineCase);

                Ending ending = engineCase.run(refreshSpecification(""));

                assertEquals(WorkerStatus.FAILED, ending.status());
                String causes = ending.causes().toString();
                assertTrue(causes.contains("the issuer may have used the refresh token '" + REFRESH + "'")
                        || causes.contains("longer wait than a renewal of the refresh token '" + REFRESH + "'"),
                        causes);
                assertFalse(causes.contains(FIRST_REFRESH), causes);
                assertEquals(1, tokenRequests().size(), refusal::toString);
            }
        }
    }

    // the provider is proved writable once a process for each provider and name: a second run on the same server
    // writes no version of the refresh token (here none rotates)
    @Test
    @Timeout(120)
    void thatASecondRunWritesNoVersionToProveTheProviderCanWrite() throws Exception {
        Simulator.oauth().rotate(false);
        try (EngineCase engineCase = oauthCase()) {
            refreshSecrets(engineCase);
            Path file = directory.resolve("dc.secrets");

            assertCompleted(engineCase.run(refreshSpecification("")));
            BasicFileAttributes first = Files.readAttributes(file, BasicFileAttributes.class);

            assertCompleted(engineCase.run(refreshSpecification("")));
            BasicFileAttributes second = Files.readAttributes(file, BasicFileAttributes.class);
            assertEquals(first.fileKey(), second.fileKey(), "the file was not written again");
            assertEquals(first.lastModifiedTime(), second.lastModifiedTime(), "the file was not written again");
            assertEquals(2, tokenRequests().size());
        }
    }

    // two tasks of one server on one refresh token: while the first runs, the second is refused before it sends
    // anything; once the first has ended, a run may use it again
    @Test
    @Timeout(120)
    void thatASecondTaskOnOneRefreshTokenIsRefused() throws Exception {
        try (EngineCase engineCase = oauthCase()) {
            refreshSecrets(engineCase);
            ScriptedSource.Hold hold = engineCase.source().hold("GET", "/page?from=1");
            Run first = engineCase.start(refreshSpecification(""));
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS));

            Ending second = engineCase.run(refreshSpecification(""));

            assertEquals(WorkerStatus.FAILED, second.status());
            assertTrue(second.causes().toString().contains("another running task uses its refresh token '" + REFRESH
                    + "'"), second.causes()::toString);
            assertEquals(1, tokenRequests().size(), "the second sent nothing");
            hold.release();
            assertCompleted(first.awaitEnd());

            assertCompleted(engineCase.run(refreshSpecification("")));
            assertEquals(2, tokenRequests().size());
        }
    }

    // DPoP without a nonce: the token request carries a proof of a key dc made for the run, the issuer binds the
    // token to it (token_type DPoP), and every request to the source carries the token as DPoP and a new proof with
    // htm, htu without the query, and ath; the source checks each as a resource server does
    @Test
    @Timeout(120)
    void thatDpopBindsTheTokenAndEveryRequestCarriesAProof() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().requireDpop(true);
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));
            List<String> refused = new CopyOnWriteArrayList<>();
            engineCase.source().script(request -> {
                Simulator.oauth().proofRefusal(request.header("DPoP"), request.method(), "https://source.test/page",
                        request.header("Authorization")).ifPresent(refused::add);
                return Answer.json("{}");
            });

            assertCompleted(engineCase.run(specification("client secret \"client-pw\"", "client credentials",
                    "bind dpop")));

            assertEquals(List.of(), refused);
            String proof = tokenRequests().getFirst().header("DPoP");
            assertNotNull(proof);
            Map<String, Object> header = decoded(proof, 0);
            assertEquals("dpop+jwt", header.get("typ"));
            assertEquals("ES256", header.get("alg"));
            assertFalse(header.get("jwk").toString().contains("\"d\""), "no private part");
            Map<String, Object> claims = decoded(proof, 1);
            assertEquals("POST", claims.get("htm"));
            assertEquals("https://issuer.test/token", claims.get("htu"));
            assertNull(claims.get("ath"), "no token yet");
            ScriptedSource.Received page = engineCase.source().requests().getFirst();
            assertTrue(page.header("Authorization").startsWith("DPoP "), page::toString);
            Map<String, Object> resource = decoded(page.header("DPoP"), 1);
            assertEquals("GET", resource.get("htm"));
            assertEquals("https://source.test/page", resource.get("htu"));
            assertNotNull(resource.get("ath"));
        }
    }

    // a redirect dc follows to the source's origin carries the DPoP token with a new proof for the hop: its own htm and
    // htu, and a jti of its own; the source checks each as a resource server does
    @Test
    @Timeout(120)
    void thatEachHopOfARedirectCarriesANewDpopProof() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().requireDpop(true);
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));
            List<String> refused = new CopyOnWriteArrayList<>();
            engineCase.source().script(request -> {
                Simulator.oauth().proofRefusal(request.header("DPoP"), request.method(),
                        "https://source.test" + request.path(), request.header("Authorization"))
                        .ifPresent(refused::add);
                return "/page".equals(request.path()) ? Answer.text(302, "") : Answer.json("{}");
            });
            engineCase.source().answerHeaders(request -> "/page".equals(request.path())
                    ? Map.of("Location", "/landing") : Map.of());

            assertCompleted(engineCase.run(specification("client secret \"client-pw\"", "client credentials",
                    "bind dpop")));

            assertEquals(List.of(), refused);
            List<ScriptedSource.Received> requests = engineCase.source().requests();
            assertEquals(List.of("/page", "/landing"), requests.stream().map(ScriptedSource.Received::path).toList());
            Map<String, Object> page = decoded(requests.get(0).header("DPoP"), 1);
            Map<String, Object> landing = decoded(requests.get(1).header("DPoP"), 1);
            assertEquals("https://source.test/page", page.get("htu"));
            assertEquals("https://source.test/landing", landing.get("htu"));
            assertEquals("GET", landing.get("htm"));
            assertNotEquals(page.get("jti"), landing.get("jti"), "a new proof for each hop");
            assertNotNull(landing.get("ath"));
        }
    }

    // DPoP with nonces: the token endpoint answers 400 use_dpop_nonce with its nonce, and dc sends the request again
    // once, with a new proof that carries it; a resource answers 401 use_dpop_nonce with its own, and dc sends the
    // request again once with a proof that carries that one, without running the login again
    @Test
    @Timeout(120)
    void thatDpopNoncesOfTheIssuerAndOfAResourceAreHonoured() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().requireDpop(true);
        Simulator.oauth().requireNonce(true);
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));
            AtomicInteger pages = new AtomicInteger();
            engineCase.source().script(_ -> pages.incrementAndGet() == 1 ? Answer.json(401, "{}") : Answer.json("{}"));
            engineCase.source().answerHeaders(request -> request.header("DPoP") != null
                    && decoded(request.header("DPoP"), 1).get("nonce") == null
                    ? Map.of("WWW-Authenticate", "DPoP error=\"use_dpop_nonce\"", "DPoP-Nonce", "resource-nonce-1")
                    : Map.of());

            assertCompleted(engineCase.run(specification("client secret \"client-pw\"", "client credentials",
                    "bind dpop")));

            List<Received> tokens = tokenRequests();
            assertEquals(2, tokens.size(), "once without the nonce, once with it");
            assertNull(decoded(tokens.get(0).header("DPoP"), 1).get("nonce"));
            assertEquals("nonce-1", decoded(tokens.get(1).header("DPoP"), 1).get("nonce"));
            List<ScriptedSource.Received> requests = engineCase.source().requests();
            assertEquals(2, requests.size());
            assertNull(decoded(requests.get(0).header("DPoP"), 1).get("nonce"));
            assertEquals("resource-nonce-1", decoded(requests.get(1).header("DPoP"), 1).get("nonce"));
            assertEquals(requests.get(0).header("Authorization"), requests.get(1).header("Authorization"),
                    "the same token: a nonce is no renewal");
        }
    }

    // every attempt carries a new proof: at the token endpoint after a 503, and at the source after a 503
    @Test
    @Timeout(120)
    void thatEachAttemptCarriesANewProof() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().requireDpop(true);
        AtomicInteger tokenAttempts = new AtomicInteger();
        Simulator.oauth().script(request -> request.line().equals(TOKEN) && tokenAttempts.incrementAndGet() == 1
                ? OAuthProvider.Answer.json(503, "{}") : null);
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));
            AtomicInteger pages = new AtomicInteger();
            engineCase.source().script(_ -> pages.incrementAndGet() == 1 ? Answer.json(503, "{}") : Answer.json("{}"));

            assertCompleted(engineCase.run(specification("client secret \"client-pw\"", "client credentials",
                    "bind dpop")));

            List<String> proofs = new ArrayList<>();
            tokenRequests().forEach(request -> proofs.add(request.header("DPoP")));
            engineCase.source().requests().forEach(request -> proofs.add(request.header("DPoP")));
            assertEquals(4, proofs.size(), proofs::toString);
            assertEquals(4, proofs.stream().distinct().count());
            assertEquals(4, proofs.stream().map(proof -> decoded(proof, 1).get("jti")).distinct().count());
        }
    }

    // an issuer that answers a DPoP token request with a Bearer token did not bind it: the login fails, and the
    // token goes nowhere
    @Test
    @Timeout(120)
    void thatABearerAnswerIsRefusedUnderBindDpop() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().tokenType("Bearer");
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));

            Ending ending = engineCase.run(specification("client secret \"client-pw\"", "client credentials",
                    "bind dpop"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("is not a DPoP token"), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().requests());
        }
    }

    // a proof is never logged, also not with debug, which logs each response; a dry run shows DPoP as the mask
    @Test
    @Timeout(120)
    void thatAProofIsInNoLogAndADryRunShowsTheMask() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        String text = specification("client secret \"client-pw\"", "client credentials", "bind dpop");
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET)).debug();

            assertCompleted(engineCase.run(text));

            List<String> proofs = new ArrayList<>();
            tokenRequests().forEach(request -> proofs.add(request.header("DPoP")));
            engineCase.source().requests().forEach(request -> proofs.add(request.header("DPoP")));
            assertEquals(2, proofs.size());
            for (String proof : proofs) {
                String signature = proof.substring(proof.lastIndexOf('.') + 1);
                log.lines().forEach(line -> assertFalse(line.contains(signature), line));
            }
            String token = engineCase.source().requests().getFirst().header("Authorization").substring(5);
            log.lines().forEach(line -> assertFalse(line.contains(token), line));
        }

        DryRun.Result result = DryRun.run(TextModels.read(text), "page", new DryRun.SavedResponse(200,
                Map.of("Content-Type", List.of("application/json")), "{}".getBytes(StandardCharsets.UTF_8)),
                Map.of(), Map.of(), Map.of());
        assertNull(result.failure(), result.failure());
        assertEquals(List.of("****"), result.request().headers().get("DPoP"));
        assertEquals(List.of("****"), result.request().headers().get("Authorization"));
    }

    // bind tls: the token is got at the issuer's mTLS alias with the bundle of client tls, bound to its certificate,
    // and used at a resource on TLS, to which the source's certificate offers the same bundle
    @Test
    @Timeout(120)
    void thatACertificateBoundTokenIsUsedWithItsCertificate() throws Exception {
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
        Simulator.oauth().bindTls(true);
        Simulator.oauth().startTls();
        try {
            tlsBundle();
            String text = specification(OAuthProvider.RESOURCE, " {\n    certificate \"tls-certs\"\n  }",
                    "client tls \"tls-certs\"", "client credentials", "bind tls",
                    OAuthProvider.RESOURCE + "/resource/page");
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().certificates(directory).bind("tls-certs", OAuthProvider.ISSUER);

                assertCompleted(engineCase.run(text));

                Received token = tokenRequests().getFirst();
                assertTrue(token.tls(), "at the mTLS alias");
                Received resource = Simulator.oauth().requests().stream()
                        .filter(request -> request.path().startsWith("/resource")).findFirst().orElseThrow();
                assertNotNull(Simulator.oauth().tokenOf(resource.header("Authorization")).orElseThrow().x5t());
            }

            // an issuer whose metadata does not say it binds tokens to certificates gets no token request
            Simulator.oauth().bindTls(false);
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().certificates(directory).bind("tls-certs", OAuthProvider.ISSUER);

                Ending ending = engineCase.run(text);

                assertEquals(WorkerStatus.FAILED, ending.status());
                assertTrue(ending.causes().toString().contains("tls_client_certificate_bound_access_tokens"),
                        ending.causes()::toString);
                assertEquals(1, tokenRequests().size(), "none more");
            }
        } finally {
            Simulator.oauth().stopTls();
        }
    }

    // profile fapi 2 refuses before the run what FAPI 2.0 does not allow: the shape of Maskinporten (a JWT bearer
    // grant, unbound), the shape of a client with a client secret, unbound, and bind tls without the source's
    // certificate on the same bundle
    @Test
    void thatFapi2RefusesItsShapesBeforeTheRun() {
        assertEquals(List.of(AuthCodes.FAPI_GRANT, AuthCodes.FAPI_UNBOUND), codes(specification(
                "client certificate \"bundle\"", "jwt bearer", "profile fapi 2")));
        assertEquals(List.of(AuthCodes.FAPI_CLIENT_PROOF, AuthCodes.FAPI_UNBOUND), codes(specification(
                "client secret \"client-pw\"", "client credentials", "profile fapi 2")));
        assertEquals(List.of(AuthCodes.TLS_BUNDLE), codes(specification("client tls \"tls-certs\"",
                "client credentials", "bind tls\n    profile fapi 2")));
        assertEquals(List.of(), codes(specification(OAuthProvider.RESOURCE, " {\n    certificate \"tls-certs\"\n  }",
                "client tls \"tls-certs\"", "client credentials", "bind tls\n    profile fapi 2",
                OAuthProvider.RESOURCE + "/resource")));
        assertEquals(List.of(), codes(specification("client key \"" + KEY + "\"", "refresh token \"" + REFRESH
                + "\"", "bind dpop\n    profile fapi 2")));
    }

    static List<String> codes(String text) {
        return SpecificationCheck.of(TextModels.read(text)).diagnostics().stream().map(Diagnostic::code).sorted()
                .toList();
    }

    // HelseID's shape passes profile fapi 2: private_key_jwt with ES256, DPoP with the issuer's nonce, the issuer
    // over TLS 1.2 or 1.3
    @Test
    @Timeout(120)
    void thatHelseIdsShapePassesFapi2() throws Exception {
        Simulator.oauth().client(new Client(CLIENT_ID, null, Map.of(KID, ec.getPublic()), material.certificate()));
        HelseIdShape.apply(Simulator.oauth());
        Simulator.oauth().startTls();
        try {
            tlsBundle();
            try (EngineCase engineCase = EngineCase.of(testServer)) {
                engineCase.source().script(_ -> Answer.json("{}"));
                engineCase.settings().mapping(Simulator.oauth().issuerOverTls()).certificates(directory)
                        .bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, ecJwk()));

                assertCompleted(engineCase.run(fapiSpecification()));

                List<Received> tokens = tokenRequests();
                assertEquals(2, tokens.size(), "the first without the issuer's nonce");
                Received token = tokens.get(1);
                assertTrue(token.tls());
                Map<String, Object> header = decoded(token.form("client_assertion"), 0);
                assertEquals("ES256", header.get("alg"));
                assertEquals("client-authentication+jwt", header.get("typ"));
                assertTrue(engineCase.source().requests().getFirst().header("Authorization").startsWith("DPoP "));
            }
        } finally {
            Simulator.oauth().stopTls();
        }
    }

    // profile fapi 2 at the start of the run: an issuer that answers over no TLS, one that takes no algorithm FAPI
    // 2.0 allows, and one that takes no DPoP with ES256 are refused, and none gets a token request
    @Test
    @Timeout(120)
    void thatFapi2RefusesAnIssuerThatDoesNotMeetIt() throws Exception {
        // over plain HTTP: the provider's issuer is not on TLS
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, ec.getPublic()));
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, ecJwk()));

            Ending ending = engineCase.run(fapiSpecification());

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("FAPI 2.0 takes TLS 1.2 or 1.3"),
                    ending.causes()::toString);
            assertEquals(List.of(), tokenRequests());
        }

        for (Map.Entry<String, List<String>> metadata : List.of(
                Map.entry("token_endpoint_auth_signing_alg_values_supported", List.of("RS256")),
                Map.entry("dpop_signing_alg_values_supported", List.of("PS256")))) {
            Simulator.oauth().reset();
            Simulator.oauth().client(new Client(CLIENT_ID, null, Map.of(KID, ec.getPublic()),
                    material.certificate()));
            HelseIdShape.apply(Simulator.oauth());
            Simulator.oauth().metadata(served -> {
                served.put(metadata.getKey(), metadata.getValue());
                return served;
            });
            Simulator.oauth().startTls();
            try {
                tlsBundle();
                try (EngineCase engineCase = EngineCase.of(testServer)) {
                    engineCase.source().script(_ -> Answer.json("{}"));
                    engineCase.settings().mapping(Simulator.oauth().issuerOverTls()).certificates(directory)
                            .bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, ecJwk()));

                    Ending ending = engineCase.run(fapiSpecification());

                    assertEquals(WorkerStatus.FAILED, ending.status(), metadata::toString);
                    String causes = ending.causes().toString();
                    assertTrue(causes.contains("FAPI 2.0 allows") || causes.contains("does not take DPoP with ES256"),
                            causes);
                    assertEquals(List.of(), tokenRequests(), metadata::toString);
                }
            } finally {
                Simulator.oauth().stopTls();
            }
        }
    }

    // HelseID's shape: a client key, client credentials, DPoP, profile fapi 2; the source's certificate offers the
    // bundle the provider's TLS endpoint asks for
    static String fapiSpecification() {
        return specification("https://source.test", " {\n    certificate \"tls-certs\"\n  }",
                "client key \"" + KEY + "\"", "client credentials", "bind dpop\n    profile fapi 2",
                "https://source.test/page");
    }

    // an issuer whose Date is more than 10 seconds off dc's clock is warned of, once a run, and the login goes on
    @Test
    @Timeout(120)
    void thatAnIssuersClockOffByMoreThanTenSecondsIsWarnedOf() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        Simulator.oauth().answerHeaders(Map.of("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(90))));
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));

            assertCompleted(engineCase.run(specification("client secret \"client-pw\"", "client credentials", "")));

            List<String> warned = log.lines().stream().filter(line -> line.contains("seconds off dc's")).toList();
            assertEquals(1, warned.size(), log.lines()::toString);
            assertTrue(warned.getFirst().contains("The clock of the issuer of the login 'provider'"), warned::toString);
        }

        Simulator.oauth().reset();
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));

            assertCompleted(engineCase.run(specification("client secret \"client-pw\"", "client credentials", "")));

            assertTrue(log.lines().stream().noneMatch(line -> line.contains("seconds off dc's")),
                    log.lines()::toString);
        }
    }

    // the certificate bundle tls-certs: the key and certificate of the material, trusting the provider's TLS endpoint
    void tlsBundle() throws Exception {
        TestCertificates.bundle(directory, "tls-certs", Map.of("secret.passphrase", TestCertificates.PASSPHRASE,
                "private.key", "key.pem", "public.certificate", "cert.pem", "trust.certificates", "trust.pem"),
                Map.of("key.pem", material.privateKeyPem().getBytes(StandardCharsets.UTF_8),
                        "cert.pem", material.certificatePem().getBytes(StandardCharsets.UTF_8),
                        "trust.pem", TestCertificates.pem(Simulator.oauth().tlsCertificate())
                                .getBytes(StandardCharsets.UTF_8)));
    }
}
