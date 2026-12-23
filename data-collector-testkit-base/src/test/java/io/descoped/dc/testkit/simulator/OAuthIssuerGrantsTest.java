package io.descoped.dc.testkit.simulator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.OAuthIssuer.Client;
import io.descoped.dc.testkit.simulator.OAuthIssuer.Received;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the kit's OAuth issuer serves, takes and refuses, asked over HTTP on a host of the kit: its metadata and its
 * changes, the client credentials grant with each client authentication (a client secret, private_key_jwt with each
 * algorithm and with a key given without an id, tls_client_auth on its TLS endpoint), the JWT bearer grant with x5c
 * and with kid, the checks of an assertion, refresh tokens that rotate, DPoP with the issuer's nonce, the
 * authorization code grant with a pushed request, PKCE and an ID token, a scripted answer and the record.
 */
class OAuthIssuerGrantsTest {

    static final Pattern CODE = Pattern.compile("[?&]code=([^&]*)");

    static final String CLIENT_ID = "client-1";
    static final String KID = "key-1";
    static final ObjectMapper JSON = new ObjectMapper();

    final OAuthIssuer issuer = new OAuthIssuer();
    final SourceHost host = SourceHost.start().serve("oauth", issuer);

    @AfterEach
    void close() {
        issuer.close();
        host.close();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(host.url("oauth") + path));
    }

    HttpResponse<String> token(String form, String authorization) throws Exception {
        return post("/token", form, authorization, null);
    }

    HttpResponse<String> post(String path, String form, String authorization, String dpop) throws Exception {
        HttpRequest.Builder request = request(path).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (dpop != null) {
            request.header("DPoP", dpop);
        }
        return send(request);
    }

    static Map<?, ?> json(HttpResponse<String> response) throws Exception {
        return JSON.readValue(response.body(), Map.class);
    }

    static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    // the code of the redirect a person's approval ends with
    static String code(String redirect) {
        Matcher code = CODE.matcher(redirect);
        assertTrue(code.find(), redirect);
        return code.group(1);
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

    static String assertion(TestKey key, JWSAlgorithm algorithm, String kid, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(kid).build(), claims);
        if (JWSAlgorithm.Family.EC.contains(algorithm)) {
            jwt.sign(new ECDSASigner(key.privateKey(), Curve.P_256));
        } else {
            jwt.sign(new RSASSASigner(key.privateKey()));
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
        return "grant_type=client_credentials&client_assertion_type=" + encode(OAuthIssuer.ASSERTION_TYPE)
                + "&client_assertion=" + assertion;
    }

    // a DPoP proof of a request with an EC key, with the nonce when there is one
    static String proof(ECKey key, String method, String url, String nonce) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().claim("htm", method).claim("htu", url)
                .issueTime(new Date()).jwtID(UUID.randomUUID().toString());
        if (nonce != null) {
            claims.claim("nonce", nonce);
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(new JOSEObjectType("dpop+jwt")).jwk(key.toPublicJWK()).build(), claims.build());
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }

    static ECKey ecKey() {
        TestKey key = TestKey.ec();
        return new ECKey.Builder(Curve.P_256, (ECPublicKey) key.publicKey())
                .privateKey((ECPrivateKey) key.privateKey()).build();
    }

    static String s256(String verifier) throws Exception {
        return Base64URL.encode(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII))).toString();
    }

    // each document by RFC 8414 and OpenID Connect, the same metadata; a change a test makes is served
    @Test
    void thatTheMetadataIsServedAndChanged() throws Exception {
        assertEquals(List.of(OAuthIssuer.ISSUER), issuer.origins());
        for (String path : List.of("/.well-known/oauth-authorization-server", "/.well-known/openid-configuration")) {
            Map<?, ?> metadata = json(send(request(path).GET()));
            assertEquals(OAuthIssuer.ISSUER, metadata.get("issuer"));
            assertEquals(OAuthIssuer.ISSUER + "/token", metadata.get("token_endpoint"));
            assertEquals(issuer.authorizationEndpoint(), metadata.get("authorization_endpoint"));
            assertTrue(((List<?>) metadata.get("token_endpoint_auth_methods_supported")).contains("private_key_jwt"));
        }
        issuer.metadata(metadata -> {
            metadata.put("issuer", "https://other.test");
            metadata.remove("token_endpoint_auth_signing_alg_values_supported");
            return metadata;
        });
        Map<?, ?> changed = json(send(request("/.well-known/oauth-authorization-server").GET()));
        assertEquals("https://other.test", changed.get("issuer"));
        assertFalse(changed.containsKey("token_endpoint_auth_signing_alg_values_supported"));
        assertEquals(1, ((List<?>) json(send(request("/jwks").GET())).get("keys")).size());
        assertEquals("no-store", send(request("/jwks").GET()).headers().firstValue("Cache-Control").orElseThrow());
    }

    // an issuer of one standard answers the other's path 404, which is no refusal
    @Test
    void thatAnIssuerOfOneDiscoveryAnswersTheOther404() throws Exception {
        OAuthIssuer openId = new OAuthIssuer("https://login.example.test", "/tenant", "/tenant/token",
                OAuthIssuer.Discovery.OPENID);
        try (SourceHost other = SourceHost.start().serve("openid", openId)) {
            String base = other.url("openid");
            assertEquals(200, send(HttpRequest.newBuilder(URI.create(base
                    + "/tenant/.well-known/openid-configuration")).GET()).statusCode());
            assertEquals(404, send(HttpRequest.newBuilder(URI.create(base
                    + "/.well-known/oauth-authorization-server/tenant")).GET()).statusCode());
            assertEquals(List.of(), openId.refusals());
        }
    }

    // a client secret by Basic: taken; in the body only when the issuer takes it there; a wrong secret and an unknown
    // client are refused
    @Test
    void thatAClientSecretIsTakenAsBasicAndInTheFormOnlyWhenTold() throws Exception {
        issuer.client(Client.withSecret(CLIENT_ID, "s3cr:t&"));
        HttpResponse<String> accepted = token("grant_type=client_credentials&scope=a%20b", basic(CLIENT_ID, "s3cr:t&"));
        assertEquals(200, accepted.statusCode(), accepted::body);
        Map<?, ?> answer = json(accepted);
        assertEquals("Bearer", answer.get("token_type"));
        assertEquals("a b", answer.get("scope"));
        assertEquals("access-token-1", answer.get("access_token"));
        OAuthIssuer.Issued issued = issuer.tokenOf("Bearer " + answer.get("access_token")).orElseThrow();
        assertEquals(CLIENT_ID, issued.clientId());

        String posted = "grant_type=client_credentials&client_id=client-1&client_secret=" + encode("s3cr:t&");
        assertEquals(400, token(posted, null).statusCode());
        assertEquals(401, token("grant_type=client_credentials", basic(CLIENT_ID, "wrong")).statusCode());
        assertEquals(401, token("grant_type=client_credentials", basic("unknown", "s3cr:t&")).statusCode());
        assertEquals(List.of("client_secret_post is not accepted", "the client secret of client-1 is wrong",
                "the client unknown is not known"), issuer.refusals());

        issuer.secretInForm(true);
        assertEquals(200, token(posted, null).statusCode());
        assertEquals(List.of("access-token-1", "access-token-2"), issuer.tokens());
        assertEquals(2, issuer.issued());
    }

    // the refresh token grant rotates: each refresh token is good once, the answer gives the next, and one used again
    // revokes the grant, its refresh tokens and the access tokens it gave; a client without a proof is refused
    @Test
    void thatARefreshTokenRotatesAndItsReuseRevokesTheGrant() throws Exception {
        issuer.client(Client.withSecret(CLIENT_ID, "pw"));
        issuer.refreshToken(CLIENT_ID, "rt-0");
        assertEquals(401, token("grant_type=refresh_token&refresh_token=rt-0&client_id=" + CLIENT_ID, null)
                .statusCode(), "never without the client's proof");

        Map<?, ?> first = json(token("grant_type=refresh_token&refresh_token=rt-0", basic(CLIENT_ID, "pw")));
        String next = (String) first.get("refresh_token");
        String access = "Bearer " + first.get("access_token");
        assertTrue(issuer.issued(access));
        Map<?, ?> second = json(token("grant_type=refresh_token&refresh_token=" + next, basic(CLIENT_ID, "pw")));
        assertFalse(issuer.revoked(next));

        HttpResponse<String> reused = token("grant_type=refresh_token&refresh_token=rt-0", basic(CLIENT_ID, "pw"));
        assertEquals(400, reused.statusCode());
        assertEquals("invalid_grant", json(reused).get("error"));
        assertTrue(issuer.revoked(next));
        assertFalse(issuer.issued(access), "its access tokens too");
        assertFalse(issuer.issued("Bearer " + second.get("access_token")));
        assertEquals(400, token("grant_type=refresh_token&refresh_token=" + second.get("refresh_token"),
                basic(CLIENT_ID, "pw")).statusCode());
    }

    // one refresh token sent many times at once: one refresh gets the next token, every other is a reuse, and the
    // grant is revoked, so a client that sends its token twice is seen whatever the timing
    @Test
    void thatARefreshTokenSentTwiceAtOnceIsAReuse() throws Exception {
        issuer.client(Client.withSecret(CLIENT_ID, "pw"));
        issuer.refreshToken(CLIENT_ID, "rt-0");
        int sends = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < sends; i++) {
                statuses.add(threads.submit(() -> {
                    start.await();
                    return token("grant_type=refresh_token&refresh_token=rt-0", basic(CLIENT_ID, "pw")).statusCode();
                }));
            }
            start.countDown();
            List<Integer> answered = new ArrayList<>();
            for (Future<Integer> status : statuses) {
                answered.add(status.get());
            }
            assertEquals(1, answered.stream().filter(status -> status == 200).count(), answered::toString);
            assertEquals(sends - 1, answered.stream().filter(status -> status == 400).count(), answered::toString);
        }
        assertTrue(issuer.revoked("rt-0"));
    }

    // private_key_jwt with each algorithm of the allow-list's families, and a key given without an id
    @Test
    void thatAClientAssertionIsTakenWithEachAlgorithm() throws Exception {
        TestKey rsa = TestKey.rsa();
        issuer.client(Client.withKey(CLIENT_ID, KID, rsa.publicKey()));
        for (JWSAlgorithm algorithm : List.of(JWSAlgorithm.RS256, JWSAlgorithm.PS256, JWSAlgorithm.RS512)) {
            HttpResponse<String> response = token(clientAssertion(assertion(rsa, algorithm, KID,
                    claims(OAuthIssuer.ISSUER).build())), null);
            assertEquals(200, response.statusCode(), response::body);
        }
        TestKey ec = TestKey.ec();
        issuer.client(Client.withKey(CLIENT_ID, KID, ec.publicKey()));
        assertEquals(200, token(clientAssertion(assertion(ec, JWSAlgorithm.ES256, KID, claims(OAuthIssuer.ISSUER)
                .build())), null).statusCode());
        TestKey ed = TestKey.ed25519();
        issuer.client(Client.withKey(CLIENT_ID, KID, ed.publicKey()));
        HttpResponse<String> response = token(clientAssertion(ed25519(ed.privateKey(), claims(OAuthIssuer.ISSUER)
                .build())), null);
        assertEquals(200, response.statusCode(), response::body);

        TestKey unnamed = TestKey.ec();
        OAuthIssuer anyKid = new OAuthIssuer().clientKey(CLIENT_ID, unnamed.publicKey());
        host.serve("any", anyKid);
        for (String kid : java.util.Arrays.asList(null, "whatever")) {
            HttpResponse<String> taken = send(HttpRequest.newBuilder(URI.create(host.url("any") + "/token"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(clientAssertion(assertion(unnamed, JWSAlgorithm.ES256,
                            kid, claims(OAuthIssuer.ISSUER).build())))));
            assertEquals(200, taken.statusCode(), taken::body);
        }
        assertEquals("ES256", ((Map<?, ?>) anyKid.assertions().getFirst().get("header")).get("alg"));
        assertEquals(OAuthIssuer.ISSUER, ((Map<?, ?>) anyKid.assertions().getFirst().get("claims")).get("aud"));
        assertEquals(List.of(), issuer.refusals());
        assertEquals(List.of(), anyKid.refusals());
    }

    // none, an HMAC, a wrong aud, a reused jti, an expired assertion, a lifetime too long, a wrong typ: refused
    @Test
    void thatAnAssertionThatFailsACheckIsRefused() throws Exception {
        TestKey rsa = TestKey.rsa();
        issuer.client(Client.withKey(CLIENT_ID, KID, rsa.publicKey()));
        assertEquals(401, token(clientAssertion(new PlainJWT(claims(OAuthIssuer.ISSUER).build()).serialize()), null)
                .statusCode());
        SignedJWT hmac = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KID).build(),
                claims(OAuthIssuer.ISSUER).build());
        byte[] shared = new byte[32];
        new SecureRandom().nextBytes(shared);
        hmac.sign(new MACSigner(shared));
        assertEquals(401, token(clientAssertion(hmac.serialize()), null).statusCode());
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER
                + "/token").build())), null).statusCode());
        String once = assertion(rsa, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER).build());
        assertEquals(200, token(clientAssertion(once), null).statusCode());
        assertEquals(401, token(clientAssertion(once), null).statusCode());
        Instant past = Instant.now().minusSeconds(300);
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER)
                .issueTime(Date.from(past)).expirationTime(Date.from(past.plusSeconds(60))).build())), null)
                .statusCode());
        issuer.maxLifetime(Duration.ofSeconds(10));
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER)
                .build())), null).statusCode());
        issuer.maxLifetime(OAuthIssuer.MAX_LIFETIME).requireType("client-authentication+jwt");
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER)
                .build())), null).statusCode());
        SignedJWT typed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KID)
                .type(new JOSEObjectType("client-authentication+jwt")).build(), claims(OAuthIssuer.ISSUER).build());
        typed.sign(new RSASSASigner(rsa.privateKey()));
        assertEquals(200, token(clientAssertion(typed.serialize()), null).statusCode());
        issuer.algorithms(Set.of("PS256"));
        assertEquals(401, token(clientAssertion(assertion(rsa, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER)
                .build())), null).statusCode());

        assertEquals(List.of("the assertion is not signed: alg none is refused", "alg HS256 is not accepted",
                "aud must be " + OAuthIssuer.ISSUER, "jti has been used before", "the assertion is expired",
                "exp is more than 10 seconds after iat", "typ must be client-authentication+jwt",
                "alg RS256 is not accepted"), issuer.refusals());
    }

    // the token endpoint as the audience, and a certificate named by its thumbprint alone, as an issuer of another
    // shape takes them; the client id beside an assertion when it is required
    @Test
    void thatTheAudienceTheThumbprintAndTheClientIdAreTakenAsTold() throws Exception {
        TestKey certified = TestKey.certified("client");
        issuer.client(Client.withCertificate(CLIENT_ID, certified.certificate()))
                .audience(OAuthIssuer.Audience.TOKEN_ENDPOINT).requireThumbprint(true).requireClientId(true);
        Base64URL thumbprint = Base64URL.encode(MessageDigest.getInstance("SHA-256")
                .digest(certified.certificate().getEncoded()));
        SignedJWT named = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.PS256).x509CertSHA256Thumbprint(thumbprint)
                .build(), claims(issuer.tokenEndpoint()).build());
        named.sign(new RSASSASigner(certified.privateKey()));
        String withId = clientAssertion(named.serialize()) + "&client_id=" + CLIENT_ID;
        HttpResponse<String> taken = token(withId, null);
        assertEquals(200, taken.statusCode(), taken::body);

        SignedJWT unnamed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.PS256)
                .x509CertChain(List.of(Base64.encode(certified.certificate().getEncoded()))).build(),
                claims(issuer.tokenEndpoint()).build());
        unnamed.sign(new RSASSASigner(certified.privateKey()));
        assertEquals(401, token(clientAssertion(unnamed.serialize()) + "&client_id=" + CLIENT_ID, null)
                .statusCode());
        SignedJWT withoutId = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.PS256)
                .x509CertSHA256Thumbprint(thumbprint).build(), claims(issuer.tokenEndpoint()).build());
        withoutId.sign(new RSASSASigner(certified.privateKey()));
        assertEquals(400, token(clientAssertion(withoutId.serialize()), null).statusCode());
        assertEquals(List.of("x5t#S256 is missing", "client_id is missing"), issuer.refusals());
    }

    // the JWT bearer grant: the grant is the proof, with x5c (the client's certificate) or with kid
    @Test
    void thatAJwtBearerGrantIsTakenWithX5cOrKid() throws Exception {
        TestKey certified = TestKey.certified("client");
        issuer.client(new Client(CLIENT_ID, null, Map.of(KID, certified.publicKey()), certified.certificate()));
        SignedJWT x5c = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .x509CertChain(List.of(Base64.encode(certified.certificate().getEncoded()))).build(),
                claims(OAuthIssuer.ISSUER).claim("scope", "s").build());
        x5c.sign(new RSASSASigner(certified.privateKey()));
        String grant = "grant_type=" + encode(OAuthIssuer.JWT_BEARER) + "&assertion=";
        assertEquals(200, token(grant + x5c.serialize(), null).statusCode());
        assertEquals(200, token(grant + assertion(certified, JWSAlgorithm.RS256, KID, claims(OAuthIssuer.ISSUER)
                .build()), null).statusCode());
        assertEquals("s", ((Map<?, ?>) issuer.assertions().getFirst().get("claims")).get("scope"));

        TestKey other = TestKey.certified("other");
        SignedJWT wrong = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                .x509CertChain(List.of(Base64.encode(other.certificate().getEncoded()))).build(),
                claims(OAuthIssuer.ISSUER).build());
        wrong.sign(new RSASSASigner(other.privateKey()));
        HttpResponse<String> refused = token(grant + wrong.serialize(), null);
        assertEquals(400, refused.statusCode());
        assertEquals("invalid_grant", json(refused).get("error"));
    }

    // tls_client_auth: on the TLS endpoint with the client's certificate; another certificate is refused in the
    // handshake, which trusts the registered clients' certificates only, and the plain endpoint with 401
    @Test
    void thatTlsClientAuthIsTakenOnTheTlsEndpointWithTheClientsCertificate() throws Exception {
        TestKey mine = TestKey.certified("mine");
        issuer.client(Client.withCertificate(CLIENT_ID, mine.certificate()));
        String mapping = issuer.startTls();
        String base = issuer.tlsUrl();
        assertTrue(base.startsWith("https://127.0.0.1:"), base);
        assertEquals("https://mtls.issuer.test=" + base + ";https://api.issuer.test=" + base, mapping);
        Map<?, ?> metadata = json(send(request("/.well-known/oauth-authorization-server").GET()));
        assertEquals(Map.of("token_endpoint", "https://mtls.issuer.test/token", "pushed_authorization_request_endpoint",
                "https://mtls.issuer.test/par"), metadata.get("mtls_endpoint_aliases"));

        String form = "grant_type=client_credentials&client_id=" + CLIENT_ID;
        HttpResponse<String> accepted = tls(base, mine, form);
        assertEquals(200, accepted.statusCode(), accepted::body);
        TestKey other = TestKey.certified("other");
        assertThrows(IOException.class, () -> tls(base, other, form));
        assertEquals(401, token(form, null).statusCode());

        List<Received> requests = issuer.requests();
        assertTrue(requests.getFirst().peerSubject() == null && !requests.getFirst().tls());
        Received first = requests.get(1);
        assertTrue(first.tls());
        assertEquals("CN=mine", first.peerSubject());
        assertEquals(CLIENT_ID, first.form("client_id"));
        assertEquals(List.of("tls_client_auth is accepted only at the mTLS endpoint"), issuer.refusals());
    }

    // a token bound to the certificate of its connection reaches the resource only with that certificate
    @Test
    void thatABoundTokenIsTakenByTheResourceWithItsCertificateAlone() throws Exception {
        TestKey mine = TestKey.certified("mine");
        issuer.client(Client.withCertificate(CLIENT_ID, mine.certificate())).bindTls(true);
        issuer.startTls();
        Map<?, ?> answer = json(tls(issuer.tlsUrl(), mine, "grant_type=client_credentials&client_id=" + CLIENT_ID));
        String authorization = "Bearer " + answer.get("access_token");
        assertNotNull(issuer.tokenOf(authorization).orElseThrow().x5t());
        assertEquals(200, tlsGet(issuer.tlsUrl() + "/resource/items", mine, authorization).statusCode());
        assertEquals(401, tlsGet(issuer.tlsUrl() + "/resource/items", mine, "Bearer another").statusCode());
    }

    HttpResponse<String> tls(String base, TestKey offered, String form) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().sslContext(context(offered)).build()) {
            return client.send(HttpRequest.newBuilder(URI.create(base + "/token"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpResponse<String> tlsGet(String url, TestKey offered, String authorization) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().sslContext(context(offered)).build()) {
            return client.send(HttpRequest.newBuilder(URI.create(url)).header("Authorization", authorization).GET()
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    // a client's context: the offered key and certificate, and the issuer's TLS certificate alone trusted
    SSLContext context(TestKey offered) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        keys.load(null, null);
        keys.setKeyEntry("client", offered.privateKey(), "p".toCharArray(), new Certificate[]{offered.certificate()});
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, "p".toCharArray());
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("server", issuer.tlsCertificate());
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        return context;
    }

    // DPoP with the issuer's nonce: a proof without it is answered with a new one, which is no refusal; the token is
    // bound to the proof's key, of type DPoP, and a resource's proof is checked against it
    @Test
    void thatADpopProofWithTheIssuersNonceBindsTheToken() throws Exception {
        issuer.client(Client.withSecret(CLIENT_ID, "pw")).requireDpop(true).requireNonce(true);
        ECKey key = ecKey();
        String url = OAuthIssuer.ISSUER + "/token";
        assertEquals(400, token("grant_type=client_credentials", basic(CLIENT_ID, "pw")).statusCode());
        HttpResponse<String> asked = post("/token", "grant_type=client_credentials", basic(CLIENT_ID, "pw"),
                proof(key, "POST", url, null));
        assertEquals(400, asked.statusCode());
        assertEquals("use_dpop_nonce", json(asked).get("error"));
        String nonce = asked.headers().firstValue("DPoP-Nonce").orElseThrow();
        HttpResponse<String> bound = post("/token", "grant_type=client_credentials", basic(CLIENT_ID, "pw"),
                proof(key, "POST", url, nonce));
        assertEquals(200, bound.statusCode(), bound::body);
        Map<?, ?> answer = json(bound);
        assertEquals("DPoP", answer.get("token_type"));
        String authorization = "DPoP " + answer.get("access_token");
        assertEquals(key.computeThumbprint().toString(), issuer.tokenOf(authorization).orElseThrow().jkt());

        SignedJWT resourceProof = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256)
                .type(new JOSEObjectType("dpop+jwt")).jwk(key.toPublicJWK()).build(), new JWTClaimsSet.Builder()
                .claim("htm", "GET").claim("htu", "https://api.example.test/items").issueTime(new Date())
                .jwtID(UUID.randomUUID().toString()).claim("ath", s256((String) answer.get("access_token"))).build());
        resourceProof.sign(new ECDSASigner(key));
        assertEquals(Optional.empty(), issuer.proofRefusal(resourceProof.serialize(), "GET",
                "https://api.example.test/items", authorization));
        assertEquals(Optional.of("the token is not sent as DPoP"), issuer.proofRefusal(resourceProof.serialize(),
                "GET", "https://api.example.test/items", "Bearer " + answer.get("access_token")));
        assertEquals(List.of("a DPoP proof is required"), issuer.refusals());
    }

    // the authorization code grant: a pushed request, the person's approval, the code once with the PKCE verifier,
    // an ID token for the client with the nonce, and a refresh token
    @Test
    void thatACodeOfAPushedRequestIsExchangedOnceWithItsVerifier() throws Exception {
        issuer.client(Client.withSecret(CLIENT_ID, "pw"));
        String verifier = "v".repeat(43);
        String redirect = "https://dc.example.test/callback";
        HttpResponse<String> pushedAnswer = post("/par", "response_type=code&client_id=" + CLIENT_ID
                + "&redirect_uri=" + encode(redirect) + "&state=s1&nonce=n1&code_challenge=" + s256(verifier)
                + "&code_challenge_method=S256&scope=" + encode("openid records"), basic(CLIENT_ID, "pw"), null);
        assertEquals(201, pushedAnswer.statusCode(), pushedAnswer::body);
        String requestUri = (String) json(pushedAnswer).get("request_uri");

        URI opened = URI.create(issuer.authorizationEndpoint() + "?client_id=" + CLIENT_ID + "&request_uri="
                + encode(requestUri));
        String approved = issuer.authorize(opened).orElseThrow();
        assertTrue(approved.startsWith(redirect + "?code="), approved);
        assertTrue(approved.contains("&state=s1&iss=" + encode(OAuthIssuer.ISSUER)), approved);
        assertEquals(Optional.empty(), issuer.authorize(opened), "the request_uri is taken once");
        String code = code(approved);

        String exchange = "grant_type=authorization_code&code=" + code + "&redirect_uri=" + encode(redirect)
                + "&code_verifier=";
        assertEquals(400, token(exchange + "w".repeat(43), basic(CLIENT_ID, "pw")).statusCode());
        HttpResponse<String> lost = token(exchange + verifier, basic(CLIENT_ID, "pw"));
        assertEquals(400, lost.statusCode(), "a code a wrong verifier was tried with is used");

        String again = issuer.authorize(URI.create(issuer.authorizationEndpoint() + "?client_id=" + CLIENT_ID
                + "&request_uri=" + encode((String) json(post("/par", "response_type=code&client_id=" + CLIENT_ID
                + "&redirect_uri=" + encode(redirect) + "&state=s2&nonce=n2&code_challenge=" + s256(verifier)
                + "&code_challenge_method=S256&scope=" + encode("openid records"), basic(CLIENT_ID, "pw"), null))
                .get("request_uri")))).orElseThrow();
        String secondCode = code(again);
        String secondExchange = "grant_type=authorization_code&code=" + secondCode + "&redirect_uri="
                + encode(redirect) + "&code_verifier=" + verifier;
        HttpResponse<String> exchanged = token(secondExchange, basic(CLIENT_ID, "pw"));
        assertEquals(200, exchanged.statusCode(), exchanged::body);
        Map<?, ?> answer = json(exchanged);
        assertNotNull(answer.get("refresh_token"));
        SignedJWT idToken = SignedJWT.parse((String) answer.get("id_token"));
        assertEquals(List.of(CLIENT_ID), idToken.getJWTClaimsSet().getAudience());
        assertEquals("n2", idToken.getJWTClaimsSet().getClaim("nonce"));
        assertEquals(400, token(secondExchange, basic(CLIENT_ID, "pw")).statusCode(), "a code is good once");
        assertNull(issuer.tokenOf("Bearer unknown").orElse(null));
    }

    // a script answers before the issuer; the record keeps every request, the scripted ones too; the issuer's headers
    // are the test's where it gives them
    @Test
    void thatAScriptAnswersAndTheRecordKeepsEveryRequest() throws Exception {
        issuer.script(request -> request.path().equals("/token")
                ? new Answer(302, null, new byte[0], Duration.ZERO).header("Location", "https://elsewhere.test/token")
                : null).answerHeaders(Map.of("Date", "Thu, 01 Jan 2026 00:00:00 GMT"));
        HttpResponse<String> redirect = token("grant_type=client_credentials", basic(CLIENT_ID, "x"));
        assertEquals(302, redirect.statusCode());
        assertEquals("https://elsewhere.test/token", redirect.headers().firstValue("Location").orElseThrow());
        HttpResponse<String> metadata = send(request("/.well-known/openid-configuration").GET());
        assertEquals(200, metadata.statusCode());
        assertEquals("Thu, 01 Jan 2026 00:00:00 GMT", metadata.headers().firstValue("Date").orElseThrow());

        List<Received> requests = issuer.requests();
        assertEquals(List.of("POST /token", "GET /.well-known/openid-configuration"),
                requests.stream().map(Received::line).toList());
        assertEquals(basic(CLIENT_ID, "x"), requests.getFirst().header("authorization"));
        assertEquals("client_credentials", requests.getFirst().form("grant_type"));
        assertNull(requests.getLast().header("Authorization"));
        assertEquals(List.of(), issuer.refusals());
        assertEquals(404, send(request("/elsewhere").GET()).statusCode());
        assertEquals(List.of("no endpoint at GET /elsewhere"), issuer.refusals());
    }
}
