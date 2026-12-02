package io.descoped.dc.core.security;

import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.MaskinportenSimulator;
import io.descoped.dc.test.simulator.Simulator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.headerClaims;
import static io.descoped.dc.api.Builders.jwt;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pin (plan rows 0.2b and 0.5b): the JWT grant dc sends to Maskinporten, as the examples send it (toll-tvinn-test,
 * altinn3-test, the FREG BRSV specifications): a JwtIdentity whose key pair and certificate come from a certificate
 * bundle, and a Post of grant_type and assertion to the token endpoint. The simulated endpoint decodes the assertion,
 * verifies its signature with the x5c certificate and checks issuer, audience and expiry as Maskinporten documents;
 * this test pins what the grant holds. The bundle is made by TestCertificates.
 */
@ExtendWith(TestServerExtension.class)
class JwtGrantPinTest {

    static final String BUNDLE = "test-certs";
    static final String CLIENT_ID = "00000000-0000-0000-0000-000000000001";
    static final String SCOPE = "test:scope/one test:scope/two";

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-jwt-test");
    }

    @BeforeEach
    void bundle() throws Exception {
        TestCertificates.pemBundle(scanDir, BUNDLE, material);
        Simulator.maskinporten().reset();
    }

    static SpecificationBuilder specification(JwtClaims claims) {
        return io.descoped.dc.api.Specification.start("JWT-GRANT", "JWT grant", "maskinporten-jwt-grant")
                .configure(context()
                        .topic("jwt-grant")
                        .variable("clientId", CLIENT_ID))
                .configure(security()
                        .identity(jwt("maskinporten", headerClaims().alg("RS256").x509CertChain(BUNDLE), claims)))
                .function(post("maskinporten-jwt-grant")
                        .url("https://ver2.maskinporten.no/token/v1/token")
                        .data(bodyPublisher().urlEncoded(jwtToken()
                                .identityId("maskinporten")
                                .bindTo("JWT_GRANT")
                                .token("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}")))
                        .validate(status().success(200)));
    }

    static JwtClaims identityClaims(String timeToLiveInSeconds) {
        JwtClaims claims = claims()
                .audience("https://ver2.maskinporten.no/")
                .issuer("${clientId}")
                .claim("scope", SCOPE)
                .claim("resource", "https://resource.example/");
        return timeToLiveInSeconds == null ? claims : claims.timeToLiveInSeconds(timeToLiveInSeconds);
    }

    void run(JwtClaims claims) {
        Worker.newBuilder()
                .specification(specification(claims))
                .configuration(Map.of(
                        "data.collector.http.hostMapping",
                        Simulator.hostMapping(testServer, "https://ver2.maskinporten.no", MaskinportenSimulator.NAME),
                        "data.collector.http.request.napOnRetryInMillis", "0"))
                .buildCertificateFactory(scanDir, BUNDLE)
                .build()
                .run();
    }

    @Test
    void thatTheGrantIsSignedWithTheBundleAndCarriesTheIdentitysClaims() throws Exception {
        run(identityClaims("30"));

        assertEquals(List.of(), Simulator.maskinporten().refusals());
        List<MaskinportenSimulator.Grant> grants = Simulator.maskinporten().grants();
        assertEquals(1, grants.size());
        Map<String, Object> header = grants.getFirst().header();
        Map<String, Object> claims = grants.getFirst().claims();

        // the header: the algorithm, the type the JWT library adds, and the bundle's certificate as the whole chain
        assertEquals(Set.of("alg", "typ", "x5c"), header.keySet());
        assertEquals("RS256", header.get("alg"));
        assertEquals("JWT", header.get("typ"));
        assertEquals(List.of(Base64.getEncoder().encodeToString(material.certificate().getEncoded())), header.get("x5c"));

        // the claims: iss is evaluated, aud is one value (not a list), custom claims are passed as written, and the
        // lifetime is exactly the time-to-live. Every claim of the identity is also sent once more under its own name,
        // issuer, audience and timeToLiveInSeconds included, as written: issuer goes out unevaluated (finding N10).
        assertEquals(Set.of("iss", "aud", "scope", "resource", "iat", "exp", "jti", "issuer", "audience", "timeToLiveInSeconds"),
                claims.keySet());
        assertEquals(CLIENT_ID, claims.get("iss"));
        assertEquals("https://ver2.maskinporten.no/", claims.get("aud"));
        assertEquals(SCOPE, claims.get("scope"));
        assertEquals("https://resource.example/", claims.get("resource"));
        assertEquals("${clientId}", claims.get("issuer"));
        assertEquals("https://ver2.maskinporten.no/", claims.get("audience"));
        assertEquals("30", claims.get("timeToLiveInSeconds"));
        assertEquals(30L, ((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue());
        assertEquals(4, UUID.fromString((String) claims.get("jti")).version(), "a random UUID");
    }

    // dc does not cap the time-to-live at what Maskinporten allows; Maskinporten refuses the grant, the refusal fails
    // the response validation, and the request is sent again as any failed request is (3 times by default), with the
    // same assertion each time; then the run fails
    @Test
    void thatAGrantLongerThanMaskinportenAllowsIsSentAndRefused() {
        JwtClaims claims = identityClaims("121");
        assertThrows(RuntimeException.class, () -> run(claims));

        assertEquals(List.of(), Simulator.maskinporten().grants());
        List<String> refusals = Simulator.maskinporten().refusals();
        assertEquals(3, refusals.size());
        assertTrue(refusals.stream().allMatch(reason -> reason.startsWith("exp is more than 120 seconds")), refusals.toString());
    }

    // without a time-to-live no grant is sent
    @Test
    void thatAGrantWithoutTimeToLiveIsNotSent() {
        JwtClaims claims = identityClaims(null);
        assertThrows(RuntimeException.class, () -> run(claims));

        assertEquals(List.of(), Simulator.maskinporten().grants());
        assertEquals(List.of(), Simulator.maskinporten().refusals());
    }
}
