package io.descoped.dc.core;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.MaskinportenSimulator;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.test.simulator.Simulator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pin (plan rows 0.2b and 0.5b): the JWT grant dc sends to Maskinporten, as the examples send it (toll-tvinn-test,
 * altinn3-test, the FREG BRSV specifications): an identity whose key pair and certificate come from a certificate
 * bundle, and a POST of grant_type and assertion to the token endpoint (F9, F10, F11, X8). What a closed source
 * receives must stay the same, so this pin keeps every assertion about what is on the wire. Each
 * test is the text of a specification (EngineCase); the token endpoint is the simulated Maskinporten, which decodes
 * the assertion, verifies its signature with the x5c certificate and checks issuer, audience and expiry as
 * Maskinporten documents. The bundle is made by TestCertificates and given to the worker as the server gives it, a
 * directory to scan. A grant without a time to live the text cannot say (model.missing-line).
 */
@ExtendWith(TestServerExtension.class)
class JwtGrantPinTest {

    static final String BUNDLE = "test-certs";
    static final String CLIENT_ID = "00000000-0000-0000-0000-000000000001";
    static final String SCOPE = "test:scope/one test:scope/two";
    static final String OTHER_CLIENT_ID = "00000000-0000-0000-0000-000000000002";
    static final String MASKINPORTEN = "https://ver2.maskinporten.no";
    static final String TOKEN = "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}";
    static final String ISSUER = "\"${clientId}\"";
    static final String THIRTY = "\"30\"";
    static final String CLIENT_ID_LINE = "parameter clientId = \"" + CLIENT_ID + "\"";
    static final String IDENTITY = "maskinporten";
    static final String ISSUER_CLAIM = "issuer";
    static final String TOKEN_REQUEST = "POST /token";
    static final String CLIENT_ID_NAME = "clientId";
    static final String ISS = "iss";
    static final Pattern GRANT_BODY = Pattern.compile(
            "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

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

    // the identity maskinporten, with the issuer and the time to live given, as a text
    static String identity(String id, String issuer, String timeToLive) {
        return """
                  identity %s jwt {
                    bundle   "test-certs"
                    issuer   %s
                    audience "https://ver2.maskinporten.no/"
                    scope    "test:scope/one test:scope/two"
                    ttl      %s
                    claim resource = "https://resource.example/"
                  }
                """.formatted(id, issuer, timeToLive);
    }

    // a grant to the token endpoint, signed with an identity, as a text; the steps after the body are given
    static String grant(String id, String identity, String token, String steps) {
        return """
                  post %s "https://ver2.maskinporten.no/token/v1/token" {
                    body form sign %s as JWT_GRANT
                      "%s"
                    %s
                  }
                """.formatted(id, identity, token, steps);
    }

    // a specification of one grant: its parameters, the issuer, the time to live and the token
    static String specification(String parameters, String issuer, String timeToLive, String token) {
        return """
                specification JWT-GRANT "JWT grant" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "jwt-grant"
                  %s

                %s
                %s}
                """.formatted(parameters, identity(IDENTITY, issuer, timeToLive), grant("maskinporten-jwt-grant", IDENTITY, token, ""));
    }

    // a grant, then a second grant, which the first calls with an argument, the second grant's parameter: the second
    // identity's issuer is that argument
    static String grantThenGrant(String argument, String argumentQuery) {
        return """
                specification JWT-GRANT "JWT grant" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "jwt-grant"
                  parameter clientId = "%s"
                  parameter clientSecret = "s3cr3t"

                %s
                %s
                %s
                %s}
                """.formatted(CLIENT_ID,
                identity(IDENTITY, ISSUER, THIRTY), identity("second", "\"${" + argument + "}\"", THIRTY),
                grant("first-grant", IDENTITY, TOKEN, "call second-grant(" + argument + " = " + argumentQuery + ")"),
                grant("second-grant(" + argument + ")", "second", TOKEN, ""));
    }

    // a case whose worker scans the bundle directory and sends the token endpoint's requests to the simulator
    EngineCase grantCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings()
                .certificates(scanDir)
                .route(testServer, MASKINPORTEN, MaskinportenSimulator.NAME);
        return engineCase;
    }

    Ending run(String specification) throws InterruptedException {
        try (EngineCase engineCase = grantCase()) {
            return engineCase.run(specification);
        }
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
    @Tag("odd")
    @Timeout(120)
    void thatTheGrantIsSignedWithTheBundleAndCarriesTheIdentitysClaims() throws Exception {
        assertEquals(Status.COMPLETED, run(specification(CLIENT_ID_LINE, ISSUER, THIRTY, TOKEN)).status());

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

        // the claims: iss is the issuer filled in, aud is one value (not a list), scope and the other claims are
        // filled in as every value is, and the lifetime is exactly the time to live. Every field of the identity is
        // also sent once more under its own name, issuer, audience, scope and timeToLiveInSeconds included, each
        // filled in (X8; before, they went out as written, the issuer unfilled: finding N10).
        assertEquals(Set.of(ISS, "aud", "scope", "resource", "iat", "exp", "jti", ISSUER_CLAIM, "audience", "timeToLiveInSeconds"),
                claims.keySet());
        assertEquals(CLIENT_ID, claims.get(ISS));
        assertEquals("https://ver2.maskinporten.no/", claims.get("aud"));
        assertEquals(SCOPE, claims.get("scope"));
        assertEquals("https://resource.example/", claims.get("resource"));
        assertEquals(CLIENT_ID, claims.get(ISSUER_CLAIM));
        assertEquals("https://ver2.maskinporten.no/", claims.get("audience"));
        assertEquals("30", claims.get("timeToLiveInSeconds"));
        assertEquals(30L, lifetime(claims));
        assertEquals(4, UUID.fromString((String) claims.get("jti")).version(), "a random UUID");
    }

    // the grant is a form: its Content-Type, grant_type and the assertion, a JWT of three parts. A grant the source
    // refuses is sent again as any failed request is (3 times by default), the same bytes each time: the body is built
    // once, before the first attempt (F8, D4). The source here is the scripted one, which refuses every grant.
    @Test
    @Timeout(120)
    void thatARefusedGrantIsSentAgainAsTheSameBytes() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir);
            engineCase.source().script(request -> Answer.json(400, "{\"error\": \"invalid_grant\"}"));
            String specification = specification(CLIENT_ID_LINE, ISSUER, THIRTY, TOKEN)
                    .replace("https://ver2.maskinporten.no/token/v1/token", EngineCase.ORIGIN + "/token");

            assertEquals(Status.FAILED, engineCase.run(specification).status());

            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of(TOKEN_REQUEST, TOKEN_REQUEST, TOKEN_REQUEST), requests.stream().map(Received::line).toList());
            assertEquals("application/x-www-form-urlencoded", requests.getFirst().header("Content-Type"));
            String body = requests.getFirst().bodyText();
            assertTrue(GRANT_BODY.matcher(body).matches(), body);
            assertTrue(requests.stream().allMatch(request -> request.bodyText().equals(body)), "the same assertion each time");
        }
    }

    // dc does not cap the time to live at what Maskinporten allows; Maskinporten refuses the grant, the refusal fails
    // the response validation, and the request is sent again as any failed request is (3 times by default); then the
    // run fails
    @Test
    @Timeout(120)
    void thatAGrantLongerThanMaskinportenAllowsIsSentAndRefused() throws Exception {
        assertEquals(Status.FAILED, run(specification(CLIENT_ID_LINE, ISSUER, "\"121\"", TOKEN)).status());

        assertEquals(List.of(), Simulator.maskinporten().grants());
        List<String> refusals = Simulator.maskinporten().refusals();
        assertEquals(3, refusals.size());
        assertTrue(refusals.stream().allMatch(reason -> reason.startsWith("exp is more than 120 seconds")), refusals.toString());
    }

    // a setting of the issuer or the time to live that is not set, or a name in the token that holds nothing, fails the
    // grant before it is sent, with a message that names the field and the setting or the name (before, the issuer
    // was the text null, a time to live of the text null failed with "Jwt time-to-live is NOT defined!", and the token
    // held the text null)
    @ParameterizedTest(name = "{0}")
    @Timeout(120)
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            identity.claims.issuer              | setting 'absent' | "30"             | ${JWT_GRANT}           | The setting 'absent'
            identity.claims.timeToLiveInSeconds | "${clientId}"    | setting 'absent' | ${JWT_GRANT}           | The setting 'absent'
            token                               | "${clientId}"    | "30"             | ${JWT_GRANT}${absent}  | The name absent
            """)
    void thatANullFailsTheGrantBeforeItIsSent(String field, String issuer, String timeToLive, String token,
                                              String what) throws Exception {
        Ending ending = run(specification(CLIENT_ID_LINE + "\n  parameter absent = setting 'absent'", issuer,
                timeToLive, "grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=" + token));

        assertEquals(Status.FAILED, ending.status());
        assertEquals("EvaluationException: " + what + " in " + field + (what.startsWith("The setting") ? " is not set"
                        : " is null") + ": a null cannot be written into a text",
                ending.causes().getLast(), ending.causes()::toString);
        assertEquals(List.of(), Simulator.maskinporten().grants());
        assertEquals(List.of(), Simulator.maskinporten().refusals());
    }

    // a variable the run gave, here a call's argument, whose value holds ${...} as a response's could: it is not
    // filled in, and the issuer it fills is that text (before, every variable of the context was evaluated, and the
    // issuer was s3cr3t, the value of clientSecret)
    @Test
    @Timeout(120)
    void thatAVariableTheRunGaveIsNotEvaluated() throws Exception {
        assertEquals(Status.COMPLETED, run(grantThenGrant("injected", "jq '\"$\\u007bclientSecret}\"'")).status());

        List<Map<String, Object>> claims = grantedClaims(2);
        assertEquals(CLIENT_ID, claims.getFirst().get(ISS));
        assertEquals("${clientSecret}", claims.get(1).get(ISS));
        assertEquals("${clientSecret}", claims.get(1).get(ISSUER_CLAIM));
    }

    // a parameter of a function cannot have the name of a parameter of the specification: one name is one value
    // (before, a call's argument hid the specification's variable of the same name in the function it called, and
    // the grant's issuer was the argument)
    @Test
    @Timeout(120)
    void thatACallsArgumentCannotHideAParameterOfTheSpecification() {
        String text = grantThenGrant(CLIENT_ID_NAME, "jq '\"other\"'");
        PlanException refused = assertThrows(PlanException.class, () -> run(text));

        assertEquals(List.of(ModelCheckCodes.NAME_TAKEN),
                refused.diagnostics().stream().map(Diagnostic::code).toList());
        assertEquals(List.of(), Simulator.maskinporten().grants());
    }

    // as the examples have it: the issuer and the time to live are parameters of the specification, each a setting
    @Test
    @Timeout(120)
    void thatDeclaredSettingsAreRead() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings()
                    .configure("spec.maskinporten.clientId", OTHER_CLIENT_ID)
                    .configure("spec.maskinporten.jwtGrant.expiration", "45");
            assertEquals(Status.COMPLETED, engineCase.run(specification("""
                    parameter clientId = setting 'maskinporten.clientId'
                      parameter jwtGrantTimeToLiveInSeconds = setting 'maskinporten.jwtGrant.expiration'""",
                    ISSUER, "\"${jwtGrantTimeToLiveInSeconds}\"", TOKEN)).status());
        }

        Map<String, Object> claims = grantedClaims(1).getFirst();
        assertEquals(OTHER_CLIENT_ID, claims.get(ISS));
        assertEquals(45L, lifetime(claims));
    }

    // a declared value that is not text, here a whole number, is used as its text (before, a ClassCastException)
    @Test
    @Timeout(120)
    void thatADeclaredNumberIsATimeToLive() throws Exception {
        assertEquals(Status.COMPLETED, run(specification(CLIENT_ID_LINE + "\n  parameter ttl = 30", ISSUER,
                "\"${ttl}\"", TOKEN)).status());

        assertEquals(30L, lifetime(grantedClaims(1).getFirst()));
    }

    // a parameter a task gives is a value: it wins over the specification's default and is never filled in, so the
    // issuer is its text (before, the grant evaluated it, and the issuer was the configuration's value)
    @Test
    @Timeout(120)
    void thatAVariableGivenToTheWorkerIsNotEvaluated() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings()
                    .configure("spec.worker.clientId", OTHER_CLIENT_ID)
                    .parameter(CLIENT_ID_NAME, "${worker}");
            assertEquals(Status.COMPLETED, engineCase.run(specification(CLIENT_ID_LINE, ISSUER, THIRTY, TOKEN)).status());
        }

        assertEquals("${worker}", grantedClaims(1).getFirst().get(ISS));
    }

    // a parameter a task gives is never read as a text either: a text with a ${ that is not a placeholder does not
    // refuse the worker, and the issuer is that text (before, the worker of a specification with a grant was refused)
    @Test
    @Timeout(120)
    void thatAVariableGivenToTheWorkerThatWouldNotParseIsSentAsItIs() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings().parameter(CLIENT_ID_NAME, "${worker +}");
            assertEquals(Status.COMPLETED, engineCase.run(specification(CLIENT_ID_LINE, ISSUER, THIRTY, TOKEN)).status());
        }

        assertEquals("${worker +}", grantedClaims(1).getFirst().get(ISS));
    }
}
