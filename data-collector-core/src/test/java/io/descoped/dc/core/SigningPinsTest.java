package io.descoped.dc.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.closed.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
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
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the token request of an oauth login, as a closed source (Maskinporten) receives it: the form with the grant
 * in it, and the grant's header and claims, decoded, with the lines of the login filled in from the parameters of the
 * specification. JwtGrantPinTest pins the grant against the simulated Maskinporten; these runs are from text,
 * against the scripted source, which serves the issuer's metadata and keeps the bytes.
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
    // the form encoded strictly: the colons of the grant type as %3A
    static final String GRANT_TYPE = "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&" + ASSERTION;
    static final String CLIENT_ID = "client one";
    static final String TOKEN = "POST /token";

    // an oauth login whose client id, scope, resource and claim read names, and a request that uses it
    static final String SPECIFICATION = """
            specification signing "a signed grant" {
              uses api 1, auth 1
              topic "signing"
              source "https://source.test"
              parameter clientId = "client one"
              parameter org      = "999999999"

              auth grant oauth {
                issuer "https://source.test/"
                client id "${clientId}"
                client certificate "test-certs"
                grant jwt bearer
                scope "scope:${clientId}"
                resource "https://resource.example/${clientId}"
                claim consumer_org = "${org}"
              }

              get page "https://source.test/page" {
                auth grant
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

    // the token request of a run of the specification
    Received grant() throws Exception {
        TestCertificates.pemBundle(scanDir, BUNDLE, material);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).bind(BUNDLE, "https://source.test/");
            engineCase.source().script(request -> switch (request.path()) {
                case "/.well-known/oauth-authorization-server" -> Answer.json("{\"issuer\": \"https://source.test/\","
                        + " \"token_endpoint\": \"https://source.test/token\"}");
                case "/token" -> Answer.json("{\"access_token\": \"t\", \"token_type\": \"Bearer\"}");
                default -> Answer.json("{}");
            });
            Ending ending = engineCase.run(SPECIFICATION);
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of("GET /.well-known/oauth-authorization-server", TOKEN, "GET /page"),
                    requests.stream().map(Received::line).toList());
            assertEquals("Bearer t", requests.get(2).header("Authorization"));
            return requests.get(1);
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

    // the token request is a form of grant_type and the assertion, nothing else, encoded strictly, with its
    // Content-Type, and no Authorization header: the grant is the proof of the client
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheTokenRequestIsAFormOfTheGrantTypeAndTheAssertion() throws Exception {
        Received request = grant();

        assertEquals(TOKEN, request.line());
        assertTrue(request.bodyText().startsWith(GRANT_TYPE), request::bodyText);
        assertEquals(3, token(request).split(DOT).length, "the grant is a JWT: header, claims and signature");
        assertEquals("application/x-www-form-urlencoded", request.header("Content-Type"));
        assertEquals(String.valueOf(request.body().length), request.header("Content-Length"));
        assertEquals(null, request.header("Authorization"));
    }

    // the grant's header is alg, x5c (the bundle's certificate) and typ. Its claims are aud, the issuer;
    // iss, the client id filled in; iat now, exp 60 seconds later, jti a random UUID; the scope, the resource and the
    // claim, each filled in. The signature is RS256 with the bundle's key
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatTheGrantHoldsTheLinesOfTheLoginFilledIn() throws Exception {
        long before = Instant.now().getEpochSecond();
        String[] token = token(grant()).split(DOT);
        long after = Instant.now().getEpochSecond();

        Map<String, Object> header = decoded(token[0]);
        // the order of the header's names is the JOSE library's (nimbus-jose-jwt), which no JSON reader reads
        // x5t#S256, the certificate's SHA-256 thumbprint, goes beside x5c for an issuer that finds a certificate by it
        assertEquals(Set.of("alg", "x5c", "x5t#S256", "typ"), header.keySet());
        assertEquals("RS256", header.get("alg"));
        assertEquals("JWT", header.get("typ"));
        assertEquals(List.of(Base64.getEncoder().encodeToString(material.certificate().getEncoded())), header.get("x5c"));

        Map<String, Object> claims = decoded(token[1]);
        assertEquals(Set.of("aud", "iss", "iat", "exp", JTI, "scope", "resource", "consumer_org"), claims.keySet());
        assertEquals("https://source.test/", claims.get("aud"), "the audience is the issuer");
        assertEquals(CLIENT_ID, claims.get("iss"), "the client id is filled in");
        assertEquals("scope:" + CLIENT_ID, claims.get("scope"), "the scope is filled in");
        assertEquals("https://resource.example/" + CLIENT_ID, claims.get("resource"), "a resource is filled in");
        assertEquals("999999999", claims.get("consumer_org"), "a claim is filled in");
        long issuedAt = ((Number) claims.get("iat")).longValue();
        assertTrue(issuedAt >= before && issuedAt <= after, () -> "iat is the time of the request: " + claims);
        assertEquals(issuedAt + 60, ((Number) claims.get("exp")).longValue());
        assertEquals(claims.get(JTI), UUID.fromString((String) claims.get(JTI)).toString());

        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(material.certificate().getPublicKey());
        signature.update((token[0] + "." + token[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(signature.verify(Base64.getUrlDecoder().decode(token[2])), "RS256 with the bundle's key");
    }
}
