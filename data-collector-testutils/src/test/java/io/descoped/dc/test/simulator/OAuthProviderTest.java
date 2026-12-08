package io.descoped.dc.test.simulator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider.Answer;
import io.descoped.dc.test.simulator.OAuthProvider.Client;
import io.descoped.dc.test.simulator.OAuthProvider.Received;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the scripted OAuth provider serves, takes and refuses: its metadata and its changes, the client credentials
 * grant with each client authentication (client_secret_basic, private_key_jwt with each algorithm, tls_client_auth on
 * its TLS endpoint), the JWT bearer grant with x5c and with kid, the checks of an assertion, a scripted answer and the
 * record. A plain client, because TestClient adds the test server's own Authorization header.
 */
@ExtendWith(TestServerExtension.class)
class OAuthProviderTest {

    static final String BASE = "/simulated/oauth";
    static final String CLIENT_ID = "client-1";
    static final String KID = "key-1";
    static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Simulator.oauth().reset();
    }

    @AfterAll
    static void stopTls() {
        Simulator.oauth().stopTls();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(testServer.testURL(BASE + path)));
    }

    HttpResponse<String> token(String form, String authorization) throws Exception {
        HttpRequest.Builder request = request("/token").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return send(request);
    }

    static Map<?, ?> json(HttpResponse<String> response) throws Exception {
        return JSON.readValue(response.body(), Map.class);
    }

    static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    static String basic(String id, String secret) {
        return "Basic " + java.util.Base64.getEncoder().encodeToString((encode(id) + ":" + encode(secret))
                .getBytes(StandardCharsets.UTF_8));
    }

    static JWTClaimsSet.Builder claims(String audience) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(CLIENT_ID).subject(CLIENT_ID).audience(audience)
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60)))
                .jwtID(UUID.randomUUID().toString());
    }

    static String assertion(KeyPair pair, JWSAlgorithm algorithm, JWTClaimsSet claims) throws Exception {
        JWSHeader header = new JWSHeader.Builder(algorithm).keyID(KID).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        if (JWSAlgorithm.Family.EC.contains(algorithm)) {
            jwt.sign(new ECDSASigner(pair.getPrivate(), com.nimbusds.jose.jwk.Curve.P_256));
        } else {
            jwt.sign(new RSASSASigner(pair.getPrivate()));
        }
        return jwt.serialize();
    }

    // an EdDSA assertion signed by hand with the JDK: the library would need Tink
    static String ed25519(PrivateKey key, JWTClaimsSet claims) throws Exception {
        String input = new JWSHeader.Builder(JWSAlgorithm.EdDSA).keyID(KID).build().toBase64URL() + "."
                + Base64URL.encode(claims.toString());
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(key);
        signature.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + Base64URL.encode(signature.sign());
    }

    static String clientAssertion(String assertion) {
        return "grant_type=client_credentials&client_assertion_type=" + encode(OAuthProvider.ASSERTION_TYPE)
                + "&client_assertion=" + assertion;
    }

    static KeyPair rsa() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    static KeyPair ec() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    static X509Certificate certificate(KeyPair pair, String name) throws Exception {
        X500Name subject = new X500Name("CN=" + name);
        Instant now = Instant.now();
        return new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(subject,
                BigInteger.ONE, Date.from(now.minus(Duration.ofDays(1))), Date.from(now.plus(Duration.ofDays(1))),
                subject, pair.getPublic()).build(new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
    }

    // both documents, the same metadata; a change a test makes is served
    @Test
    void thatTheMetadataIsServedAndChanged() throws Exception {
        for (String path : List.of("/.well-known/oauth-authorization-server", "/.well-known/openid-configuration")) {
            Map<?, ?> metadata = json(send(request(path).GET()));
            assertEquals(OAuthProvider.ISSUER, metadata.get("issuer"));
            assertEquals(OAuthProvider.ISSUER + "/token", metadata.get("token_endpoint"));
            assertTrue(((List<?>) metadata.get("token_endpoint_auth_methods_supported")).contains("private_key_jwt"));
        }
        Simulator.oauth().metadata(metadata -> {
            metadata.put("issuer", "https://other.test");
            metadata.remove("token_endpoint_auth_signing_alg_values_supported");
            return metadata;
        });
        Map<?, ?> changed = json(send(request("/.well-known/oauth-authorization-server").GET()));
        assertEquals("https://other.test", changed.get("issuer"));
        assertFalse(changed.containsKey("token_endpoint_auth_signing_alg_values_supported"));
        assertEquals(1, ((List<?>) json(send(request("/jwks").GET())).get("keys")).size());
    }

    // client_secret_basic: taken; a secret in the body, a wrong secret and an unknown client are refused
    @Test
    void thatAClientSecretIsTakenOnlyAsBasic() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, "s3cr:t&"));
        HttpResponse<String> accepted = token("grant_type=client_credentials&scope=a%20b", basic(CLIENT_ID, "s3cr:t&"));
        assertEquals(200, accepted.statusCode(), accepted::body);
        Map<?, ?> answer = json(accepted);
        assertEquals("Bearer", answer.get("token_type"));
        assertEquals("a b", answer.get("scope"));
        OAuthProvider.Issued issued = Simulator.oauth().tokenOf("Bearer " + answer.get("access_token")).orElseThrow();
        assertEquals(CLIENT_ID, issued.clientId());

        assertEquals(400, token("grant_type=client_credentials&client_id=client-1&client_secret=s3cr", null)
                .statusCode());
        assertEquals(401, token("grant_type=client_credentials", basic(CLIENT_ID, "wrong")).statusCode());
        assertEquals(401, token("grant_type=client_credentials", basic("unknown", "s3cr:t&")).statusCode());
        assertEquals(List.of("client_secret_post is not taken", "the client secret of client-1 is wrong",
                "the client unknown is not known"), Simulator.oauth().refusals());
    }

    // the refresh token grant rotates: each refresh token is good once, the answer gives the next, and one used again
    // revokes the grant, its refresh tokens and the access tokens it gave; a client without a proof is refused
    @Test
    void thatARefreshTokenRotatesAndItsReuseRevokesTheGrant() throws Exception {
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, "pw"));
        Simulator.oauth().refreshToken(CLIENT_ID, "rt-0");
        assertEquals(401, token("grant_type=refresh_token&refresh_token=rt-0&client_id=" + CLIENT_ID, null)
                .statusCode(), "never without the client's proof");

        Map<?, ?> first = json(token("grant_type=refresh_token&refresh_token=rt-0", basic(CLIENT_ID, "pw")));
        String next = (String) first.get("refresh_token");
        String access = "Bearer " + first.get("access_token");
        assertTrue(Simulator.oauth().issued(access));
        Map<?, ?> second = json(token("grant_type=refresh_token&refresh_token=" + next, basic(CLIENT_ID, "pw")));
        assertFalse(Simulator.oauth().revoked(next));

        HttpResponse<String> reused = token("grant_type=refresh_token&refresh_token=rt-0", basic(CLIENT_ID, "pw"));
        assertEquals(400, reused.statusCode());
        assertEquals("invalid_grant", json(reused).get("error"));
        assertTrue(Simulator.oauth().revoked(next));
        assertFalse(Simulator.oauth().issued(access), "its access tokens too");
        assertFalse(Simulator.oauth().issued("Bearer " + second.get("access_token")));
        assertEquals(400, token("grant_type=refresh_token&refresh_token=" + second.get("refresh_token"),
                basic(CLIENT_ID, "pw")).statusCode());
    }

    // private_key_jwt with each algorithm of the allow-list's families
    @Test
    void thatAClientAssertionIsTakenWithEachAlgorithm() throws Exception {
        KeyPair rsa = rsa();
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        for (JWSAlgorithm algorithm : List.of(JWSAlgorithm.RS256, JWSAlgorithm.PS256, JWSAlgorithm.RS512)) {
            HttpResponse<String> response = token(clientAssertion(assertion(rsa, algorithm, claims(OAuthProvider.ISSUER)
                    .build())), null);
            assertEquals(200, response.statusCode(), response::body);
        }
        KeyPair ec = ec();
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, ec.getPublic()));
        assertEquals(200, token(clientAssertion(assertion(ec, JWSAlgorithm.ES256, claims(OAuthProvider.ISSUER)
                .build())), null).statusCode());
        KeyPair ed = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, ed.getPublic()));
        HttpResponse<String> response = token(clientAssertion(ed25519(ed.getPrivate(), claims(OAuthProvider.ISSUER)
                .build())), null);
        assertEquals(200, response.statusCode(), response::body);
        assertEquals(List.of(), Simulator.oauth().refusals());
    }

    // none, an HMAC, a wrong aud, a reused jti, an expired assertion, a lifetime too long, a wrong typ: refused
    @Test
    void thatAnAssertionThatFailsACheckIsRefused() throws Exception {
        KeyPair rsa = rsa();
        Simulator.oauth().client(Client.withKey(CLIENT_ID, KID, rsa.getPublic()));
        assertEquals(401, token(clientAssertion(new PlainJWT(claims(OAuthProvider.ISSUER).build()).serialize()), null)
                .statusCode());
        SignedJWT hmac = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KID).build(),
                claims(OAuthProvider.ISSUER).build());
        byte[] shared = new byte[32];
        new SecureRandom().nextBytes(shared);
        hmac.sign(new MACSigner(shared));
        assertEquals(401, token(clientAssertion(hmac.serialize()), null).statusCode());
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER
                + "/token").build())), null).statusCode());
        String once = assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER).build());
        assertEquals(200, token(clientAssertion(once), null).statusCode());
        assertEquals(401, token(clientAssertion(once), null).statusCode());
        Instant past = Instant.now().minusSeconds(300);
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER)
                .issueTime(Date.from(past)).expirationTime(Date.from(past.plusSeconds(60))).build())), null)
                .statusCode());
        Simulator.oauth().maxLifetime(Duration.ofSeconds(10));
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER)
                .build())), null).statusCode());
        Simulator.oauth().maxLifetime(OAuthProvider.MAX_LIFETIME);
        Simulator.oauth().requireType("client-authentication+jwt");
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER)
                .build())), null).statusCode());
        SignedJWT typed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID)
                .type(new JOSEObjectType("client-authentication+jwt")).build(), claims(OAuthProvider.ISSUER).build());
        typed.sign(new RSASSASigner(rsa.getPrivate()));
        assertEquals(200, token(clientAssertion(typed.serialize()), null).statusCode());
        Simulator.oauth().algorithms(Set.of("PS256"));
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER)
                .build())), null).statusCode());

        assertEquals(List.of("the assertion is not signed: alg none is refused", "alg HS256 is not taken",
                "aud must be " + OAuthProvider.ISSUER, "jti has been used before", "the assertion is expired",
                "exp is more than 10 seconds after iat", "typ must be client-authentication+jwt",
                "alg RS256 is not taken"), Simulator.oauth().refusals());
    }

    // the JWT bearer grant: the grant is the proof, with x5c (the client's certificate) or with kid
    @Test
    void thatAJwtBearerGrantIsTakenWithX5cOrKid() throws Exception {
        KeyPair rsa = rsa();
        X509Certificate certificate = certificate(rsa, "client");
        Simulator.oauth().client(new Client(CLIENT_ID, null, Map.of(KID, rsa.getPublic()), certificate));
        SignedJWT x5c = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .x509CertChain(List.of(Base64.encode(certificate.getEncoded()))).build(),
                claims(OAuthProvider.ISSUER).claim("scope", "s").build());
        x5c.sign(new RSASSASigner(rsa.getPrivate()));
        String grant = "grant_type=" + encode(OAuthProvider.JWT_BEARER) + "&assertion=";
        assertEquals(200, token(grant + x5c.serialize(), null).statusCode());
        assertEquals(200, token(grant + assertion(rsa, JWSAlgorithm.RS256, claims(OAuthProvider.ISSUER).build()),
                null).statusCode());

        KeyPair other = rsa();
        SignedJWT wrong = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .x509CertChain(List.of(Base64.encode(certificate(other, "other").getEncoded()))).build(),
                claims(OAuthProvider.ISSUER).build());
        wrong.sign(new RSASSASigner(other.getPrivate()));
        HttpResponse<String> refused = token(grant + wrong.serialize(), null);
        assertEquals(400, refused.statusCode());
        assertEquals("invalid_grant", json(refused).get("error"));
    }

    // tls_client_auth: on the TLS endpoint with the client's certificate; another certificate is refused in the
    // handshake, which trusts the registered clients' certificates only, and the plain endpoint with 401
    @Test
    void thatTlsClientAuthIsTakenOnTheTlsEndpointWithTheClientsCertificate() throws Exception {
        KeyPair pair = rsa();
        X509Certificate mine = certificate(pair, "mine");
        Simulator.oauth().client(Client.withCertificate(CLIENT_ID, mine));
        String base = Simulator.oauth().startTls();
        assertTrue(OAuthProvider.hostMapping(testServer).endsWith(";" + OAuthProvider.MTLS + "=" + base + ";"
                + OAuthProvider.RESOURCE + "=" + base));
        Map<?, ?> metadata = json(send(request("/.well-known/oauth-authorization-server").GET()));
        assertEquals(Map.of("token_endpoint", OAuthProvider.MTLS + "/token", "pushed_authorization_request_endpoint",
                OAuthProvider.MTLS + "/par"), metadata.get("mtls_endpoint_aliases"));

        String form = "grant_type=client_credentials&client_id=" + CLIENT_ID;
        HttpResponse<String> accepted = tls(base, pair, mine, form);
        assertEquals(200, accepted.statusCode(), accepted::body);
        KeyPair otherPair = rsa();
        X509Certificate other = certificate(otherPair, "other");
        assertThrows(IOException.class, () -> tls(base, otherPair, other, form));
        assertEquals(401, token(form, null).statusCode());

        List<Received> requests = Simulator.oauth().requests();
        assertTrue(requests.getFirst().peerSubject() == null && !requests.getFirst().tls());
        Received first = requests.get(1);
        assertTrue(first.tls());
        assertEquals("CN=mine", first.peerSubject());
        assertEquals(CLIENT_ID, first.form("client_id"));
    }

    HttpResponse<String> tls(String base, KeyPair pair, X509Certificate certificate, String form) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        keys.load(null, null);
        keys.setKeyEntry("client", pair.getPrivate(), "p".toCharArray(), new Certificate[]{certificate});
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, "p".toCharArray());
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("server", Simulator.oauth().tlsCertificate());
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        try (HttpClient client = HttpClient.newBuilder().sslContext(context).build()) {
            return client.send(HttpRequest.newBuilder(URI.create(base + "/token"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    // a script answers before the provider; the record keeps every request, the scripted ones too
    @Test
    void thatAScriptAnswersAndTheRecordKeepsEveryRequest() throws Exception {
        Simulator.oauth().script(request -> request.path().equals("/token")
                ? Answer.redirect("https://elsewhere.test/token") : null);
        HttpResponse<String> redirect = token("grant_type=client_credentials", basic(CLIENT_ID, "x"));
        assertEquals(302, redirect.statusCode());
        assertEquals("https://elsewhere.test/token", redirect.headers().firstValue("Location").orElseThrow());
        assertEquals(200, send(request("/.well-known/openid-configuration").GET()).statusCode());

        List<Received> requests = Simulator.oauth().requests();
        assertEquals(List.of("POST /token", "GET /.well-known/openid-configuration"),
                requests.stream().map(Received::line).toList());
        assertEquals(basic(CLIENT_ID, "x"), requests.getFirst().header("authorization"));
        assertEquals("client_credentials", requests.getFirst().form("grant_type"));
        assertNull(requests.getLast().header("Authorization"));
        assertEquals(List.of(), Simulator.oauth().refusals());
    }
}
