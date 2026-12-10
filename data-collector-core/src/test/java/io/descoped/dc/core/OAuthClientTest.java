package io.descoped.dc.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.RSAKey;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.closed.EntraShape;
import io.descoped.dc.test.closed.TestCertificates;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.testkit.log.CapturedLog;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.test.simulator.OAuthProvider.Client;
import io.descoped.dc.test.simulator.OAuthProvider.Received;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The client of an oauth login (auth 1) against the scripted OAuth provider of the test utilities, which checks what a
 * real issuer checks: each grant (client credentials, JWT bearer) with each proof of the client (client secret, client
 * key, client certificate, client tls), what dc refuses before it sends anything (a credential not bound to the
 * issuer, an algorithm the key does not sign with, a key that is not one dc signs with), where a client secret goes
 * (Authorization: Basic to the token endpoint, nowhere else), a new assertion for each attempt, an error answer whose
 * description is logged with what the login sent masked, a redirect that fails the login, and secret '...' kept out of
 * the stream, the logs, a failure and a dry run's answer.
 */
@ExtendWith(TestServerExtension.class)
class OAuthClientTest {

    static final String CLIENT_ID = "client-1";
    static final String CLIENT_SECRET = "s3cr3t-client-pw:+&=";
    static final String TOKEN = "POST /token";
    static final String KEY = "client-key";
    static final String KID = "key-1";
    static final ObjectMapper JSON = new ObjectMapper();

    // one oauth login of a grant and a client line, which the page uses
    static final String SPECIFICATION = """
            specification CLIENT "a client of an OAuth provider" {
              uses api 1, auth 1
              topic "client"
              source "https://source.test"

              auth provider oauth {
                issuer "https://issuer.test"
                client id "client-1"
                %s
                grant %s
                scope "read"
              }

              get page "https://source.test/page" {
                auth provider
              }
            }
            """;

    static TestCertificates.Material material;
    static KeyPair rsa;

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-oauth-client");
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        rsa = generator.generateKeyPair();
    }

    @BeforeEach
    void reset() {
        Simulator.oauth().reset();
    }

    static String specification(String client, String grant) {
        return SPECIFICATION.formatted(client, grant);
    }

    // a case whose issuer is the provider and whose source answers every request
    EngineCase oauthCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().oauth(testServer);
        engineCase.source().script(_ -> Answer.json("{}"));
        return engineCase;
    }

    static String jwk(KeyPair pair) {
        return new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate()).keyID(KID).build()
                .toJSONString();
    }

    // PKCS#8 as PEM on one line, as the safe-configuration provider holds a secret: the PEM's Base64 is read without
    // its line breaks
    static String pkcs8(PrivateKey key) {
        return "-----BEGIN PRIVATE KEY-----" + Base64.getEncoder().encodeToString(key.getEncoded())
                + "-----END PRIVATE KEY-----";
    }

    static Map<String, Object> decoded(String jwt, int part) throws Exception {
        return JSON.readValue(Base64.getUrlDecoder().decode(jwt.split("\\.")[part]), new TypeReference<>() {
        });
    }

    static List<Received> tokenRequests() {
        return Simulator.oauth().requests().stream().filter(request -> request.line().equals(TOKEN)).toList();
    }

    static void assertIssued(EngineCase engineCase, Ending ending) {
        assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        assertEquals(List.of(), Simulator.oauth().refusals());
        String authorization = engineCase.source().requests().getLast().header("Authorization");
        assertTrue(Simulator.oauth().issued(authorization), authorization);
        assertEquals(CLIENT_ID, Simulator.oauth().tokenOf(authorization).orElseThrow().clientId());
    }

    // client credentials with a client secret: the secret goes as Authorization: Basic to the token endpoint, and
    // nowhere else: not in the form, not to the metadata, not to the source
    @Test
    @Timeout(120)
    void thatAClientSecretGoesOnlyAsBasicToTheTokenEndpoint() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));

            Ending ending = engineCase.run(specification("client secret \"client-pw\"", "client credentials"));

            assertIssued(engineCase, ending);
            List<Received> tokens = tokenRequests();
            assertEquals(1, tokens.size());
            Received token = tokens.getFirst();
            assertTrue(token.header("Authorization").startsWith("Basic "), token.header("Authorization"));
            assertEquals(Map.of("grant_type", "client_credentials", "scope", "read"), token.form());
            for (Received request : Simulator.oauth().requests()) {
                assertFalse(request.body().contains("s3cr3t"), request::body);
                if (!request.line().equals(TOKEN)) {
                    assertNull(request.header("Authorization"), request::line);
                }
            }
            engineCase.source().requests().forEach(request -> {
                assertFalse(String.valueOf(request.header("Authorization")).startsWith("Basic"), request::line);
                assertFalse(request.bodyText().contains("s3cr3t"), request::line);
            });
        }
    }

    // client credentials with a key in the secrets provider (a JWK): private_key_jwt, the assertion's header names
    // the key's kid, its claims iss and sub the client, aud the issuer, a jti and a lifetime of 60 seconds
    @Test
    @Timeout(120)
    void thatAClientKeySignsAClientAssertion() throws Exception {
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        Simulator.oauth().requireType("client-authentication+jwt");
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

            Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

            assertIssued(engineCase, ending);
            Received token = tokenRequests().getFirst();
            assertNull(token.header("Authorization"));
            assertEquals(OAuthProvider.ASSERTION_TYPE, token.form("client_assertion_type"));
            String assertion = token.form("client_assertion");
            Map<String, Object> header = decoded(assertion, 0);
            assertEquals(Map.of("alg", "PS256", "typ", "client-authentication+jwt", "kid", KID), header,
                    "the first algorithm the key signs with that the issuer takes");
            Map<String, Object> claims = decoded(assertion, 1);
            assertEquals(CLIENT_ID, claims.get("iss"));
            assertEquals(CLIENT_ID, claims.get("sub"));
            assertEquals(OAuthProvider.ISSUER, claims.get("aud"));
            assertEquals(60L, ((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue());
        }
    }

    // keys of each kind dc signs with, as PKCS#8: an EC key on P-256 signs with ES256, an Ed25519 key with EdDSA; the
    // key id is the key's JWK thumbprint
    @Test
    @Timeout(120)
    void thatAnEcAndAnEd25519KeySignWithTheirAlgorithms() throws Exception {
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair p256 = ec.generateKeyPair();
        KeyPair ed25519 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Map<String, KeyPair> keys = new LinkedHashMap<>();
        keys.put("ES256", p256);
        keys.put("EdDSA", ed25519);
        for (Map.Entry<String, KeyPair> key : keys.entrySet()) {
            Simulator.oauth().reset();
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().bind(KEY, OAuthProvider.ISSUER)
                        .secrets(directory, Map.of(KEY, pkcs8(key.getValue().getPrivate())));
                // the provider knows the key by the kid dc gives it: the thumbprint, read from the first refusal
                Ending refused = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));
                assertEquals(WorkerStatus.FAILED, refused.status());
                assertEquals(1, tokenRequests().size(), refused.causes()::toString);
                String kid = (String) decoded(tokenRequests().getFirst().form("client_assertion"), 0).get("kid");
                assertEquals(key.getKey(), decoded(tokenRequests().getFirst().form("client_assertion"), 0).get("alg"));
                Simulator.oauth().reset();
                Simulator.oauth().client(Client.withKey(CLIENT_ID, kid, key.getValue().getPublic()));

                assertIssued(engineCase, engineCase.run(specification("client key \"" + KEY + "\"",
                        "client credentials")));
            }
        }
    }

    // client credentials with a certificate bundle: private_key_jwt, the certificate as x5c
    @Test
    @Timeout(120)
    void thatAClientCertificateSignsAClientAssertion() throws Exception {
        TestCertificates.pemBundle(directory, "client-certs", material);
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().certificates(directory).bind("client-certs", OAuthProvider.ISSUER);

            Ending ending = engineCase.run(specification("client certificate \"client-certs\"",
                    "client credentials"));

            assertIssued(engineCase, ending);
            Received token = tokenRequests().getFirst();
            Map<String, Object> header = decoded(token.form("client_assertion"), 0);
            assertEquals(List.of(Base64.getEncoder().encodeToString(material.certificate().getEncoded())),
                    header.get("x5c"));
            assertEquals(thumbprint(), header.get("x5t#S256"));
            assertEquals("client-authentication+jwt", header.get("typ"));
            assertEquals(OAuthProvider.ISSUER, decoded(token.form("client_assertion"), 1).get("aud"));
            assertEquals(CLIENT_ID, token.form("client_id"), "the client id beside the assertion");
        }
    }

    // the shape of Entra's v2.0 endpoint for a tenant: its issuer has a path and only OpenID Connect's metadata, and it
    // takes an assertion with the certificate's x5t#S256, of typ JWT, whose aud is its token endpoint, which the login
    // says with audience token endpoint; without the line, the assertion's aud is the issuer, and it is refused
    @Test
    @Timeout(120)
    void thatACertificateLoginOfEntrasShapeSaysItsAudience() throws Exception {
        TestCertificates.pemBundle(directory, "client-certs", material);
        String issuer = EntraShape.issuer(EntraShape.TENANT);
        String text = ENTRA.formatted("client certificate \"client-certs\"\n    audience token endpoint");
        for (boolean audience : List.of(true, false)) {
            Simulator.oauth().reset();
            EntraShape.apply(Simulator.oauth());
            Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
            try (EngineCase engineCase = EngineCase.of(testServer)) {
                engineCase.source().script(_ -> Answer.json("{}"));
                engineCase.settings().mapping(EntraShape.hostMapping(testServer)).certificates(directory)
                        .bind("client-certs", issuer);

                Ending ending = engineCase.run(audience ? text : text.replace("\n    audience token endpoint", ""));

                List<Received> tokens = Simulator.oauth().requests().stream().filter(request -> request.line()
                        .equals("POST /" + EntraShape.TENANT + "/oauth2/v2.0/token")).toList();
                assertEquals(1, tokens.size(), ending.causes()::toString);
                Map<String, Object> claims = decoded(tokens.getFirst().form("client_assertion"), 1);
                if (!audience) {
                    assertEquals(WorkerStatus.FAILED, ending.status());
                    // RFC 7523bis's assertion: aud the issuer, typ client-authentication+jwt, refused at its type
                    // before its audience is read
                    assertEquals(issuer, claims.get("aud"));
                    assertEquals("client-authentication+jwt", decoded(tokens.getFirst().form("client_assertion"), 0)
                            .get("typ"));
                    assertEquals(List.of("typ must be JWT"), Simulator.oauth().refusals());
                    continue;
                }
                assertIssued(engineCase, ending);
                Map<String, Object> header = decoded(tokens.getFirst().form("client_assertion"), 0);
                assertEquals("JWT", header.get("typ"));
                assertEquals(thumbprint(), header.get("x5t#S256"));
                assertEquals(EntraShape.tokenEndpoint(EntraShape.TENANT), claims.get("aud"));
                assertEquals(CLIENT_ID, claims.get("iss"));
                assertEquals(CLIENT_ID, claims.get("sub"));
                assertEquals(Map.of("grant_type", "client_credentials", "scope",
                        "https://graph.microsoft.com/.default", "client_id", CLIENT_ID, "client_assertion_type",
                        OAuthProvider.ASSERTION_TYPE), without(tokens.getFirst().form(), "client_assertion"));
                assertEquals(List.of("GET /.well-known/oauth-authorization-server/" + EntraShape.TENANT + "/v2.0",
                        "GET /" + EntraShape.TENANT + "/v2.0/.well-known/openid-configuration"),
                        Simulator.oauth().requests().stream().map(Received::line).filter(line -> line.startsWith(
                                "GET")).toList(), "RFC 8414's path answers 404: dc asks OpenID Connect's next");
            }
        }
    }

    // a client secret against Entra's shape works as it is: HTTP Basic to the tenant's token endpoint
    @Test
    @Timeout(120)
    void thatAClientSecretLoginOfEntrasShapeIsIssued() throws Exception {
        EntraShape.apply(Simulator.oauth());
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(_ -> Answer.json("{}"));
            engineCase.settings().mapping(EntraShape.hostMapping(testServer))
                    .bind("client-pw", EntraShape.issuer(EntraShape.TENANT))
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));

            assertIssued(engineCase, engineCase.run(ENTRA.formatted("client secret \"client-pw\"")));
        }
    }

    // audience token endpoint sets the aud of a JWT bearer grant too, for an issuer that takes that audience; without
    // the line, the issuer, which that issuer refuses
    @Test
    @Timeout(120)
    void thatAJwtBearerGrantTakesTheTokenEndpointAsItsAudienceWhenTheLoginSaysSo() throws Exception {
        for (boolean audience : List.of(true, false)) {
            Simulator.oauth().reset();
            Simulator.oauth().audience(OAuthProvider.Audience.TOKEN_ENDPOINT);
            Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

                Ending ending = engineCase.run(specification("client key \"" + KEY + "\""
                        + (audience ? "\n    audience token endpoint" : ""), "jwt bearer"));

                Map<String, Object> claims = decoded(tokenRequests().getFirst().form("assertion"), 1);
                if (audience) {
                    assertIssued(engineCase, ending);
                    assertEquals(Simulator.oauth().tokenEndpoint(), claims.get("aud"));
                    assertEquals("JWT", decoded(tokenRequests().getFirst().form("assertion"), 0).get("typ"));
                } else {
                    assertEquals(WorkerStatus.FAILED, ending.status());
                    assertEquals(OAuthProvider.ISSUER, claims.get("aud"));
                }
            }
        }
    }

    // an oauth login at Entra's shape, of its tenant
    static final String ENTRA = """
            specification ENTRA "a client of a tenant" {
              uses api 1, auth 1
              topic "entra"
              source "https://source.test"

              auth entra oauth {
                issuer "https://login.microsoftonline.com/aaaabbbb-0000-cccc-1111-dddd2222eeee/v2.0"
                client id "client-1"
                %s
                grant client credentials
                scope "https://graph.microsoft.com/.default"
              }

              get page "https://source.test/page" {
                auth entra
              }
            }
            """;

    static String thumbprint() throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(material.certificate().getEncoded()));
    }

    static Map<String, String> without(Map<String, String> form, String name) {
        Map<String, String> rest = new LinkedHashMap<>(form);
        rest.remove(name);
        return rest;
    }

    // the JWT bearer grant signed with a key: the grant names the key's kid
    @Test
    @Timeout(120)
    void thatAJwtBearerGrantIsSignedWithAClientKey() throws Exception {
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

            Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "jwt bearer"));

            assertIssued(engineCase, ending);
            Received token = tokenRequests().getFirst();
            assertEquals(OAuthProvider.JWT_BEARER, token.form("grant_type"));
            assertEquals(KID, decoded(token.form("assertion"), 0).get("kid"));
            assertEquals("read", decoded(token.form("assertion"), 1).get("scope"));
        }
    }

    // the JWT bearer grant signed with a certificate bundle, as Maskinporten takes it
    @Test
    @Timeout(120)
    void thatAJwtBearerGrantIsSignedWithAClientCertificate() throws Exception {
        TestCertificates.pemBundle(directory, "client-certs", material);
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().certificates(directory).bind("client-certs", OAuthProvider.ISSUER);

            assertIssued(engineCase, engineCase.run(specification("client certificate \"client-certs\"",
                    "jwt bearer")));
            assertEquals(OAuthProvider.JWT_BEARER, tokenRequests().getFirst().form("grant_type"));
        }
    }

    // client tls: tls_client_auth at the issuer's mTLS alias, the bundle's certificate in the TLS handshake, only the
    // client id in the form
    @Test
    @Timeout(120)
    void thatClientTlsOffersTheBundleAtTheMtlsAlias() throws Exception {
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
        Simulator.oauth().startTls();
        try {
            tlsBundle(material);
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().certificates(directory).bind("tls-certs", OAuthProvider.ISSUER);

                Ending ending = engineCase.run(specification("client tls \"tls-certs\"", "client credentials"));

                assertIssued(engineCase, ending);
                Received token = tokenRequests().getFirst();
                assertTrue(token.tls(), "sent to the mTLS alias");
                assertEquals(material.certificate().getSubjectX500Principal().getName(), token.peerSubject());
                assertEquals(Map.of("grant_type", "client_credentials", "scope", "read", "client_id", CLIENT_ID),
                        token.form());
                assertNull(token.header("Authorization"));
            }
        } finally {
            Simulator.oauth().stopTls();
        }
    }

    // client tls with a certificate the provider was not given: the TLS endpoint trusts the certificates of its
    // registered clients only, so the handshake refuses it, the login fails, and the provider got no request over TLS
    @Test
    @Timeout(120)
    void thatClientTlsWithACertificateTheProviderWasNotGivenIsRefusedInTheHandshake() throws Exception {
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, material.certificate()));
        Simulator.oauth().startTls();
        try {
            tlsBundle(TestCertificates.generate("dc-oauth-other"));
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().certificates(directory).bind("tls-certs", OAuthProvider.ISSUER);

                Ending ending = engineCase.run(specification("client tls \"tls-certs\"", "client credentials"));

                assertEquals(WorkerStatus.FAILED, ending.status(), ending.causes()::toString);
                assertTrue(ending.causes().toString().contains("The login 'provider' failed"),
                        ending.causes()::toString);
                assertTrue(Simulator.oauth().requests().stream().noneMatch(Received::tls),
                        () -> Simulator.oauth().requests().toString());
                assertEquals(List.of(), engineCase.source().lines());
            }
        } finally {
            Simulator.oauth().stopTls();
        }
    }

    // the certificate bundle tls-certs: the key and certificate of the material, trusting the provider's TLS endpoint
    void tlsBundle(TestCertificates.Material offered) throws Exception {
        TestCertificates.bundle(directory, "tls-certs", Map.of("secret.passphrase", TestCertificates.PASSPHRASE,
                "private.key", "key.pem", "public.certificate", "cert.pem", "trust.certificates", "trust.pem"),
                Map.of("key.pem", offered.privateKeyPem().getBytes(StandardCharsets.UTF_8),
                        "cert.pem", offered.certificatePem().getBytes(StandardCharsets.UTF_8),
                        "trust.pem", TestCertificates.pem(Simulator.oauth().tlsCertificate())
                                .getBytes(StandardCharsets.UTF_8)));
    }

    // a credential not bound to the login's issuer is refused at the start of the run: nothing is sent, not even to
    // the metadata; without any binding, the same
    @Test
    @Timeout(120)
    void thatACredentialNotBoundToTheIssuerIsRefusedBeforeAnyRequest() throws Exception {
        for (String bound : List.of("https://other.issuer.test", "")) {
            Simulator.oauth().reset();
            try (EngineCase engineCase = oauthCase()) {
                if (!bound.isEmpty()) {
                    engineCase.settings().bind(KEY, bound);
                }
                engineCase.settings().secrets(directory, Map.of(KEY, jwk(rsa)));

                Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

                assertEquals(WorkerStatus.FAILED, ending.status());
                String causes = ending.causes().toString();
                assertTrue(causes.contains("is not bound to its issuer"), causes);
                assertTrue(causes.contains("data.collector.credentials.client-key.issuers"), causes);
                assertEquals(List.of(), Simulator.oauth().requests());
                assertEquals(List.of(), engineCase.source().requests());
            }
        }
    }

    // dc signs with no algorithm but those of the key it has, and never with none or an HMAC: an issuer that takes
    // only HS256 and none gets no token request, and a key that is an HMAC's, or names HS256, is refused before
    // anything is signed
    @Test
    @Timeout(120)
    void thatNoneAndHs256AreRefusedBeforeAnythingIsSent() throws Exception {
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        Simulator.oauth().metadata(metadata -> {
            metadata.put("token_endpoint_auth_signing_alg_values_supported", List.of("HS256", "none"));
            return metadata;
        });
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

            Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("takes no algorithm its key signs with"),
                    ending.causes()::toString);
            assertEquals(List.of(), tokenRequests());
        }

        for (String key : List.of("{\"kty\": \"oct\", \"k\": \"c2VjcmV0LXNlY3JldC1zZWNyZXQtc2VjcmV0\"}",
                jwk(rsa).replace("\"kty\"", "\"alg\":\"HS256\",\"kty\""))) {
            Simulator.oauth().reset();
            Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
            try (EngineCase engineCase = oauthCase()) {
                engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, key));

                Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

                assertEquals(WorkerStatus.FAILED, ending.status());
                assertTrue(ending.causes().toString().contains("cannot sign"), ending.causes()::toString);
                assertEquals(List.of(), tokenRequests());
                assertFalse(ending.causes().toString().contains("c2VjcmV0"), ending.causes()::toString);
            }
        }
    }

    // the provider takes an assertion once, for the audience it is: each attempt dc makes after a 503 carries an
    // assertion of its own, so the third is taken
    @Test
    @Timeout(120)
    void thatEachAttemptCarriesANewAssertion() throws Exception {
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        List<String> seen = new CopyOnWriteArrayList<>();
        Simulator.oauth().script(request -> {
            if (!request.line().equals(TOKEN)) {
                return null;
            }
            seen.add(request.form("client_assertion"));
            return seen.size() < 3 ? OAuthProvider.Answer.json(503, "{}") : null;
        });
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

            Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

            assertIssued(engineCase, ending);
            assertEquals(3, seen.size());
            assertEquals(3, seen.stream().distinct().count(), "a new assertion each time");
            assertEquals(3, seen.stream().map(assertion -> {
                try {
                    return decoded(assertion, 1).get("jti");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).distinct().count());
        }
    }

    // an error answer fails the login with its status and error code; its error_description is logged with every
    // value the login sent masked, here the assertion and the client secret it echoes
    @Test
    @Timeout(120)
    void thatAnErrorDescriptionIsLoggedWithWhatTheLoginSentMasked() throws Exception {
        Simulator.oauth().script(request -> request.line().equals(TOKEN)
                ? OAuthProvider.Answer.json(400, "{\"error\": \"invalid_client\", \"error_description\": \"you sent "
                + request.form("client_assertion") + " and " + CLIENT_SECRET + "\"}") : null);
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

            Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("refused it: 400 invalid_client"), causes);
            assertFalse(causes.contains("you sent"), causes);
            String assertion = tokenRequests().getFirst().form("client_assertion");
            List<String> refused = log.lines().stream().filter(line -> line.contains("refused it")).toList();
            assertEquals(1, refused.size(), log.lines()::toString);
            assertTrue(refused.getFirst().contains("invalid_client: you sent **** and"), refused::toString);
            log.lines().forEach(line -> assertFalse(line.contains(assertion), line));
        }

        Simulator.oauth().reset();
        Simulator.oauth().script(request -> request.line().equals(TOKEN)
                ? OAuthProvider.Answer.json(401, "{\"error\": \"invalid_client\", \"error_description\": \"the"
                + " secret " + CLIENT_SECRET + " is wrong\"}") : null);
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", CLIENT_SECRET));

            Ending ending = engineCase.run(specification("client secret \"client-pw\"", "client credentials"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(log.lines().stream().anyMatch(line -> line.contains("the secret **** is wrong")),
                    log.lines()::toString);
            log.lines().forEach(line -> assertFalse(line.contains("s3cr3t"), line));
            assertFalse(CommonUtils.captureStackTrace(ending.failure()).contains("s3cr3t"));
        }
    }

    // a redirect from the token endpoint fails the login: dc follows none, and the token request goes nowhere else
    @Test
    @Timeout(120)
    void thatARedirectFromTheTokenEndpointFailsTheLogin() throws Exception {
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        Simulator.oauth().script(request -> request.line().equals(TOKEN)
                ? OAuthProvider.Answer.redirect("https://elsewhere.test/token") : null);
        try (EngineCase engineCase = oauthCase()) {
            engineCase.settings().bind(KEY, OAuthProvider.ISSUER).secrets(directory, Map.of(KEY, jwk(rsa)));

            Ending ending = engineCase.run(specification("client key \"" + KEY + "\"", "client credentials"));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("a redirect, which dc does not follow"),
                    ending.causes()::toString);
            assertEquals(1, tokenRequests().size());
            assertEquals(List.of(), engineCase.source().requests());
        }
    }

    // secret '...': the source gets the secret where the text puts it, and it is in neither the stream (content and
    // manifest), the logs, the health nor a dry run's answer, which shows the mask
    @Test
    @Timeout(120)
    void thatASecretValueReachesTheSourceOnly() throws Exception {
        String text = """
                specification SECRET "a secret value" {
                  uses api 1, jq 1
                  topic "secret"
                  source "https://source.test"
                  parameter password = secret 'source.password'

                  post page "https://source.test/page" {
                    header X-Key = "key ${password}"
                    body form "password=${password}"
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """;
        String secret = "s3cr3t-value";
        try (CapturedLog log = CapturedLog.open(); EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().health().secrets(directory, Map.of("source.password", secret))
                    .bindOrigins("source.password", "https://source.test");
            engineCase.source().script(_ -> Answer.json("{\"items\": [{\"id\": \"1\"}]}"));

            Run run = engineCase.start(text);
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("key " + secret, engineCase.source().requests().getFirst().header("X-Key"));
            assertEquals("password=" + secret, engineCase.source().requests().getFirst().bodyText());
            for (Message message : engineCase.messages("secret")) {
                for (String key : message.contents().keySet()) {
                    assertFalse(message.text(key).contains(secret), () -> key + ": " + message.text(key));
                }
            }
            String health = WorkerHealthPinTest.rendered(engineCase.health(run)).toString();
            assertFalse(health.contains(secret), health);
            log.lines().forEach(line -> assertFalse(line.contains(secret), line));
        }

        DryRun.Result result = DryRun.run(TextModels.read(text), "page",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")),
                        "{\"items\": [{\"id\": \"1\"}]}".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(),
                Map.of());
        String printed = DryRunPrinter.print(result);
        assertNull(result.failure(), result.failure());
        assertEquals(List.of("****"), result.request().headers().get("X-Key"));
        assertFalse(printed.contains(secret), printed);
    }

    // a secret the worker's secrets provider does not hold, or a worker without one, fails the run with the name of
    // the secret and nothing sent
    @Test
    @Timeout(120)
    void thatASecretThatCannotBeReadFailsTheRun() throws Exception {
        String text = """
                specification SECRET "a secret value" {
                  uses api 1
                  topic "secret"
                  source "https://source.test"
                  parameter password = secret 'absent'

                  get page "https://source.test/page" {
                    header X-Key = "${password}"
                  }
                }
                """;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().bindOrigins("absent", "https://source.test");
            engineCase.source().script(_ -> Answer.json("{}"));
            Ending ending = engineCase.run(text);
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("no secrets provider"), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().requests());
        }
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().secrets(directory, Map.of("other", "x")).bindOrigins("absent", "https://source.test");
            engineCase.source().script(_ -> Answer.json("{}"));
            Ending ending = engineCase.run(text);
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("The secret 'absent'"), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().requests());
        }
    }
}
