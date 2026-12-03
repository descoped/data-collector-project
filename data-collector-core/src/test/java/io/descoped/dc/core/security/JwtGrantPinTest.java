package io.descoped.dc.core.security;

import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.PostBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.node.builder.SpecificationContextBuilder;
import io.descoped.dc.core.el.EvaluationException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.headerClaims;
import static io.descoped.dc.api.Builders.jwt;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    static final String OTHER_CLIENT_ID = "00000000-0000-0000-0000-000000000002";
    static final String GRANT_URL = "https://ver2.maskinporten.no/token/v1/token";
    static final String TOKEN = "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}";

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
        return specification(context().variable("clientId", CLIENT_ID), claims);
    }

    static SpecificationBuilder specification(SpecificationContextBuilder context, JwtClaims claims) {
        return specification(context, claims, TOKEN);
    }

    static SpecificationBuilder specification(SpecificationContextBuilder context, JwtClaims claims, String token) {
        return io.descoped.dc.api.Specification.start("JWT-GRANT", "JWT grant", "maskinporten-jwt-grant")
                .configure(context.topic("jwt-grant"))
                .configure(security()
                        .identity(jwt("maskinporten", headerClaims().alg("RS256").x509CertChain(BUNDLE), claims)))
                .function(grant("maskinporten-jwt-grant", "maskinporten", token));
    }

    // a grant, then a second grant, which the first executes with an input variable the run gives it: the second
    // identity's issuer is that variable
    static SpecificationBuilder grantThenGrant(String inputVariable, String inputExpression) {
        return io.descoped.dc.api.Specification.start("JWT-GRANT", "JWT grant", "first-grant")
                .configure(context()
                        .topic("jwt-grant")
                        .variable("clientId", CLIENT_ID)
                        .variable("clientSecret", "s3cr3t"))
                .configure(security()
                        .identity(jwt("maskinporten", headerClaims().alg("RS256").x509CertChain(BUNDLE), identityClaims("30")))
                        .identity(jwt("second", headerClaims().alg("RS256").x509CertChain(BUNDLE),
                                identityClaims("30").issuer("${" + inputVariable + "}"))))
                .function(grant("first-grant", "maskinporten")
                        .pipe(execute("second-grant").inputVariable(inputVariable, eval(inputExpression))))
                .function(grant("second-grant", "second"));
    }

    static PostBuilder grant(String id, String identityId) {
        return grant(id, identityId, TOKEN);
    }

    static PostBuilder grant(String id, String identityId, String token) {
        return post(id)
                .url(GRANT_URL)
                .data(bodyPublisher().urlEncoded(jwtToken()
                        .identityId(identityId)
                        .bindTo("JWT_GRANT")
                        .token(token)))
                .validate(status().success(200));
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
        worker(specification(claims), Map.of()).build().run();
    }

    // a worker of a specification, with the simulator's host mapping and more configuration
    Worker.WorkerBuilder worker(SpecificationBuilder specification, Map<String, String> configuration) {
        Map<String, String> all = new LinkedHashMap<>(configuration);
        all.put("data.collector.http.hostMapping",
                Simulator.hostMapping(testServer, "https://ver2.maskinporten.no", MaskinportenSimulator.NAME));
        all.put("data.collector.http.request.napOnRetryInMillis", "0");
        return Worker.newBuilder()
                .specification(specification)
                .configuration(all)
                .buildCertificateFactory(scanDir, BUNDLE);
    }

    // the claims of each grant the simulator accepted; none was refused
    static List<Map<String, Object>> grantedClaims(int grants) {
        assertEquals(List.of(), Simulator.maskinporten().refusals());
        List<Map<String, Object>> claims = Simulator.maskinporten().grants().stream()
                .map(MaskinportenSimulator.Grant::claims)
                .toList();
        assertEquals(grants, claims.size());
        return claims;
    }

    static long lifetime(Map<String, Object> claims) {
        return ((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue();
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

    // an expression of the issuer, the time to live or the token that is null fails the grant before it is sent, with a
    // message that names the field (before, the issuer was the text null, a time to live of the text null failed
    // with "Jwt time-to-live is NOT defined!", and the token held the text null)
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            identity.claims.issuer               | ${ENV.absent} | 30            | ${JWT_GRANT}
            identity.claims.timeToLiveInSeconds  | ${clientId}   | ${ENV.absent} | ${JWT_GRANT}
            token                                | ${clientId}   | 30            | ${JWT_GRANT}${ENV.absent}
            """)
    void thatANullFailsTheGrantBeforeItIsSent(String field, String issuer, String timeToLive, String token) {
        Worker worker = worker(specification(context().variable("clientId", CLIENT_ID),
                identityClaims(timeToLive).issuer(issuer), token), Map.of()).build();

        RuntimeException failure = assertThrows(RuntimeException.class, worker::run);

        Throwable cause = failure;
        while (cause != null && !(cause instanceof EvaluationException)) {
            cause = cause.getCause();
        }
        assertNotNull(cause, failure::toString);
        assertEquals("The expression ${ENV.absent} in " + field + " is null: a null cannot be written into a text",
                cause.getMessage());
        assertEquals(List.of(), Simulator.maskinporten().grants());
        assertEquals(List.of(), Simulator.maskinporten().refusals());
    }

    // a variable the run gave, here an execute's input, whose value holds ${...} as a response's could: it is not
    // evaluated, and the issuer it fills is that text (before, every variable of the context was evaluated, and the
    // issuer was s3cr3t, the value of clientSecret)
    @Test
    void thatAVariableTheRunGaveIsNotEvaluated() {
        worker(grantThenGrant("injected", "${'${clientSecret}'}"), Map.of()).build().run();

        List<Map<String, Object>> claims = grantedClaims(2);
        assertEquals(CLIENT_ID, claims.getFirst().get("iss"));
        assertEquals("${clientSecret}", claims.get(1).get("iss"));
        assertEquals("${injected}", claims.get(1).get("issuer"));
    }

    // a variable the specification declares is the value it was evaluated to when the run started until the run gives
    // it another: the second grant's issuer is the execute's input, other, as at every other node (before, the grant
    // evaluated the declared text again, and the issuer was the specification's value)
    @Test
    void thatADeclaredVariableIsTheValueTheRunGaveIt() {
        worker(grantThenGrant("clientId", "${'other'}"), Map.of()).build().run();

        List<Map<String, Object>> claims = grantedClaims(2);
        assertEquals(CLIENT_ID, claims.getFirst().get("iss"));
        assertEquals("other", claims.get(1).get("iss"));
    }

    // as the examples have it: the issuer and the time to live are variables the specification declares, each read
    // from the configuration
    @Test
    void thatDeclaredEnvironmentVariablesAreEvaluated() {
        worker(specification(context()
                        .variable("clientId", "${ENV.'maskinporten.clientId'}")
                        .variable("jwtGrantTimeToLiveInSeconds", "${ENV.'maskinporten.jwtGrant.expiration'}"),
                identityClaims("${jwtGrantTimeToLiveInSeconds}")),
                Map.of("spec.maskinporten.clientId", OTHER_CLIENT_ID, "spec.maskinporten.jwtGrant.expiration", "45"))
                .build().run();

        Map<String, Object> claims = grantedClaims(1).getFirst();
        assertEquals(OTHER_CLIENT_ID, claims.get("iss"));
        assertEquals(45L, lifetime(claims));
    }

    // a declared value that is not text is used as it is (before, a ClassCastException)
    @Test
    void thatADeclaredNumberIsATimeToLive() {
        worker(specification(context().variable("clientId", CLIENT_ID).variable("ttl", 30), identityClaims("${ttl}")),
                Map.of()).build().run();

        assertEquals(30L, lifetime(grantedClaims(1).getFirst()));
    }

    // a variable given to the worker is a value: it wins over the specification's and is never evaluated, so the
    // issuer is its text (before, the grant evaluated it, and the issuer was the configuration's value)
    @Test
    void thatAVariableGivenToTheWorkerIsNotEvaluated() {
        worker(specification(identityClaims("30")), Map.of("spec.worker.clientId", OTHER_CLIENT_ID))
                .variable("clientId", "${ENV.'worker.clientId'}")
                .build().run();

        assertEquals("${ENV.'worker.clientId'}", grantedClaims(1).getFirst().get("iss"));
    }

    // a variable given to the worker is never compiled either: a text that would not parse as an expression does not
    // refuse the worker, and the issuer is that text (before, the worker of a specification with a grant was refused)
    @Test
    void thatAVariableGivenToTheWorkerThatWouldNotParseIsSentAsItIs() {
        worker(specification(identityClaims("30")), Map.of())
                .variable("clientId", "${ENV.'worker.clientId' +}")
                .build().run();

        assertEquals("${ENV.'worker.clientId' +}", grantedClaims(1).getFirst().get("iss"));
    }
}
