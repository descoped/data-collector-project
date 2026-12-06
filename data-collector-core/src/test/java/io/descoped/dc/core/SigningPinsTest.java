package io.descoped.dc.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of a signed body, as a closed source (Maskinporten) receives it: the body with the grant in it, and the grant's
 * header and claims, decoded (inventory F9, X6, X8; section 5: `body text sign`, and an identity whose audience and
 * scope read names, which no example has). JwtGrantPinTest pins the grant against the simulated Maskinporten
 * with literal values; these runs are from text, against the scripted source, which keeps the bytes.
 *
 * The bundle is made by TestCertificates in a directory the case gives the worker, as the server gives its
 * certificate directory.
 */
@ExtendWith(TestServerExtension.class)
class SigningPinsTest {

    static final String BUNDLE = "test-certs";
    static final String DOT = "\\.";
    static final String JTI = "jti";
    static final String ASSERTION = "assertion=";
    static final String GRANT_TYPE = "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&client=client one&" + ASSERTION;
    static final String CLIENT_ID = "client one";

    // an identity whose audience, scope and claim read names, and a POST of a grant;
    // the blank is the body's encoding, form or text
    static final String SPECIFICATION = """
            specification signing "a signed grant" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "signing"
              parameter clientId = "client one"
              parameter aud      = "https://audience.example/"
              identity grant jwt {
                bundle   "test-certs"
                issuer   "${clientId}"
                audience "${aud}"
                scope    "scope:${clientId}"
                ttl      "30"
                claim resource = "https://resource.example/${clientId}"
              }

              post token "https://source.test/token" {
                body %s sign grant as JWT_GRANT "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&client=${clientId}&assertion=${JWT_GRANT}"
              }
            }
            """;

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-signing-pins");
    }

    // the one request of a run of the specification with a body of the encoding
    Received grant(String encoding) throws Exception {
        TestCertificates.pemBundle(scanDir, BUNDLE, material);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir);
            engineCase.source().script(request -> Answer.json("{}"));
            Ending ending = engineCase.run(SPECIFICATION.formatted(encoding));
            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(1, requests.size(), requests::toString);
            return requests.getFirst();
        }
    }

    static String token(Received request) {
        String body = request.bodyText();
        return body.substring(body.indexOf(ASSERTION) + ASSERTION.length());
    }

    static Map<String, Object> decoded(String part) throws Exception {
        return new ObjectMapper().readValue(Base64.getUrlDecoder().decode(part), new TypeReference<LinkedHashMap<String, Object>>() {
        });
    }

    // X6, F9: a signed form is the filled text with the grant put in, nothing URL-encoded (the space of the client id
    // is sent as it is), with its Content-Type
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatASignedFormSendsTheFilledTextWithTheGrantAndEncodesNothing() throws Exception {
        Received request = grant("form");

        assertEquals("POST /token", request.line());
        assertTrue(request.bodyText().startsWith(GRANT_TYPE), request::bodyText);
        assertEquals(3, token(request).split(DOT).length, "the grant is a JWT: header, claims and signature");
        assertEquals("application/x-www-form-urlencoded", request.header("Content-Type"));
        assertEquals(String.valueOf(request.body().length), request.header("Content-Length"));
    }

    // section 5, `body text sign`: the same text with the grant put in, and no Content-Type
    @Test
    @Timeout(60)
    void thatASignedTextBodySendsTheFilledTextWithTheGrantAndNoContentType() throws Exception {
        Received request = grant("text");

        assertEquals("POST /token", request.line());
        assertTrue(request.bodyText().startsWith(GRANT_TYPE), request::bodyText);
        assertEquals(3, token(request).split(DOT).length, "the grant is a JWT: header, claims and signature");
        assertNull(request.header("Content-Type"));
        assertEquals(String.valueOf(request.body().length), request.header("Content-Length"));
    }

    // X8, F9: the grant's header is alg, x5c (the bundle's certificate) and typ, in that order. Its claims, in this
    // order: iss, the issuer filled in; aud, the audience filled in; then every field of the identity again under its
    // own name, filled in as every value is (audience, issuer, scope, timeToLiveInSeconds), with the claims, filled in
    // too, sorted by name among them; then iat (now), exp (iat plus the time to live) and jti (a random UUID). The
    // scope is sent only as the claim scope. The signature is RS256 with the bundle's key (before, every field but the
    // issuer went out as written: finding N10)
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheGrantSendsEveryFieldOfTheIdentityFilledIn() throws Exception {
        long before = Instant.now().getEpochSecond();
        String[] token = token(grant("form")).split(DOT);
        long after = Instant.now().getEpochSecond();

        Map<String, Object> header = decoded(token[0]);
        assertEquals(List.of("alg", "x5c", "typ"), List.copyOf(header.keySet()));
        assertEquals("RS256", header.get("alg"));
        assertEquals("JWT", header.get("typ"));
        assertEquals(List.of(Base64.getEncoder().encodeToString(material.certificate().getEncoded())), header.get("x5c"));

        Map<String, Object> claims = decoded(token[1]);
        assertEquals(List.of("iss", "aud", "audience", "issuer", "resource", "scope", "timeToLiveInSeconds", "iat", "exp", JTI),
                List.copyOf(claims.keySet()));
        assertEquals("client one", claims.get("iss"));
        assertEquals("https://audience.example/", claims.get("aud"), "the audience is filled in");
        assertEquals("https://audience.example/", claims.get("audience"));
        assertEquals(CLIENT_ID, claims.get("issuer"), "the issuer is sent again, filled in");
        assertEquals("https://resource.example/" + CLIENT_ID, claims.get("resource"), "a claim is filled in");
        assertEquals("scope:" + CLIENT_ID, claims.get("scope"), "the scope is filled in");
        assertEquals("30", claims.get("timeToLiveInSeconds"));
        long issuedAt = ((Number) claims.get("iat")).longValue();
        assertTrue(issuedAt >= before && issuedAt <= after, () -> "iat is the time of the request: " + claims);
        assertEquals(issuedAt + 30, ((Number) claims.get("exp")).longValue());
        assertEquals(claims.get(JTI), UUID.fromString((String) claims.get(JTI)).toString());

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(material.certificate().getPublicKey());
        signature.update((token[0] + "." + token[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(signature.verify(Base64.getUrlDecoder().decode(token[2])), "RS256 with the bundle's key");
    }
}
