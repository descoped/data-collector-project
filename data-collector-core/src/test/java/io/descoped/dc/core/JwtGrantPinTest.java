package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.closed.TestCertificates;
import io.descoped.dc.test.closed.ClosedSources;
import io.descoped.dc.test.closed.MaskinportenSimulator;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pin: the JWT grant of an oauth login (auth 1, grant jwt bearer), as a specification sends it to Maskinporten: the
 * token endpoint from the issuer's metadata, and a POST of grant_type and assertion to it, the grant signed with the
 * key of a certificate bundle and holding the claims Digdir lists and no other. What a closed source receives is on the wire, so this pin keeps every assertion about it.
 * Each test is the text of a specification (EngineCase); the issuer is the simulated Maskinporten, which serves its
 * metadata, decodes the assertion, verifies its signature with the x5c certificate and refuses what Digdir documents
 * it refuses; or the scripted source, which serves metadata of its own. The bundle is made by TestCertificates and
 * given to the worker as the server gives it, a directory to scan.
 */
@ExtendWith(TestServerExtension.class)
class JwtGrantPinTest {

    static final String BUNDLE = "test-certs";
    static final String CLIENT_ID = "00000000-0000-0000-0000-000000000001";
    static final String SCOPE = "test:scope/one test:scope/two";
    static final String OTHER_CLIENT_ID = "00000000-0000-0000-0000-000000000002";
    static final String TEST_ISSUER = "https://test.maskinporten.no/";
    static final String CLIENT_ID_LINE = "parameter clientId = \"" + CLIENT_ID + "\"";
    static final String CLIENT = "\"${clientId}\"";
    static final String ISS = "iss";
    static final String TOKEN_REQUEST = "POST /token";
    static final String METADATA = "/.well-known/oauth-authorization-server";
    static final String OIDC = "/tenant/.well-known/openid-configuration";
    static final String BACKOFF = "data.collector.http.backoff.first";
    // the form, encoded strictly: the colons of the grant type as %3A
    // the issuers the bundle is bound to: the operator's data.collector.credentials.test-certs.issuers
    static final String[] ISSUERS = {TEST_ISSUER, "https://source.test/", "https://source.test/tenant"};
    static final Pattern GRANT_BODY = Pattern.compile("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer"
            + "&assertion=[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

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
        ClosedSources.maskinporten().reset();
    }

    // a specification of one oauth login, which the page uses: its parameters, its issuer, its client id and lines
    // after its scope
    static String specification(String parameters, String issuer, String clientId, String lines) {
        return """
                specification JWT-GRANT "JWT grant" {
                  uses api 1, auth 1
                  topic "jwt-grant"
                  source "https://source.test"
                  %s

                  auth maskinporten oauth {
                    issuer "%s"
                    client id %s
                    client certificate "test-certs"
                    grant jwt bearer
                    scope "test:scope/one test:scope/two"
                    %s
                  }

                  get page "https://source.test/page" {
                    auth maskinporten
                  }
                }
                """.formatted(parameters, issuer, clientId, lines);
    }

    static String specification(String parameters, String clientId, String lines) {
        return specification(parameters, TEST_ISSUER, clientId, lines);
    }

    // a case whose worker scans the bundle directory, sends Maskinporten's requests to the simulator and the source's
    // to the scripted source, which answers every request
    EngineCase grantCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().certificates(scanDir).maskinporten(testServer).bind(BUNDLE, ISSUERS);
        engineCase.source().script(_ -> Answer.json("{}"));
        return engineCase;
    }

    Ending run(String specification) throws InterruptedException {
        try (EngineCase engineCase = grantCase()) {
            return engineCase.run(specification);
        }
    }

    // the claims of each grant the simulator accepted; none was refused
    static List<Map<String, Object>> grantedClaims(int grants) {
        assertEquals(List.of(), ClosedSources.maskinporten().refusals());
        List<Map<String, Object>> claims = ClosedSources.maskinporten().grants().stream()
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
    void thatTheGrantIsSignedWithTheBundleAndHoldsDigdirsClaimsOnly() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, CLIENT, """
                    resource "https://resource.example/"
                        claim consumer_org = "999999999\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(java.util.Optional.of(SCOPE), ClosedSources.maskinporten().scopeOf(engineCase.source().requests()
                    .getFirst().header("Authorization")), "the kind sets the header, Bearer and the token");
        }

        List<MaskinportenSimulator.Grant> grants = ClosedSources.maskinporten().grants();
        assertEquals(List.of(), ClosedSources.maskinporten().refusals());
        assertEquals(1, grants.size());
        Map<String, Object> header = grants.getFirst().header();
        Map<String, Object> claims = grants.getFirst().claims();

        // the header: the algorithm, the type the JWT library adds, the bundle's certificate as the whole chain, and its
        // SHA-256 thumbprint, which Maskinporten's simulator does not read
        assertEquals(Set.of("alg", "typ", "x5c", "x5t#S256"), header.keySet());
        assertEquals("RS256", header.get("alg"));
        assertEquals("JWT", header.get("typ"));
        assertEquals(List.of(Base64.getEncoder().encodeToString(material.certificate().getEncoded())), header.get("x5c"));

        // the claims Digdir lists, and no other: aud the issuer, one value; iss the client id filled in; scope;
        // resource, one value a string; a claim line; iat, exp 60 seconds later and a random jti
        assertEquals(Set.of(ISS, "aud", "scope", "resource", "consumer_org", "iat", "exp", "jti"), claims.keySet());
        assertEquals(CLIENT_ID, claims.get(ISS));
        assertEquals(TEST_ISSUER, claims.get("aud"));
        assertEquals(SCOPE, claims.get("scope"));
        assertEquals("https://resource.example/", claims.get("resource"));
        assertEquals("999999999", claims.get("consumer_org"));
        assertEquals(60L, lifetime(claims));
        assertEquals(4, UUID.fromString((String) claims.get("jti")).version(), "a random UUID");
    }

    // two resource lines are an array of two
    @Test
    @Timeout(120)
    void thatTwoResourcesAreAnArray() throws Exception {
        assertEquals(WorkerStatus.COMPLETED, run(specification(CLIENT_ID_LINE, CLIENT, """
                resource "https://one.example/"
                    resource "https://two.example/\"""")).status());

        assertEquals(List.of("https://one.example/", "https://two.example/"), grantedClaims(1).getFirst()
                .get("resource"));
    }

    // the metadata of the issuer, RFC 8414's, names the token endpoint; the grant is a form of grant_type and the
    // assertion, a JWT of three parts, encoded strictly. A grant the endpoint refuses (a 400) is final: it is not sent
    // again, and the login fails. The issuer here is the scripted source, with metadata of its own and a token endpoint
    // that refuses every grant.
    @Test
    @Timeout(120)
    void thatTheTokenEndpointComesFromTheMetadataAndARefusedGrantFailsAtOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).bind(BUNDLE, ISSUERS);
            engineCase.source().script(request -> switch (request.path()) {
                case METADATA -> Answer.json("{\"issuer\": \"https://source.test/\", \"token_endpoint\":"
                        + " \"https://source.test/token\"}");
                default -> Answer.json(400, "{\"error\": \"invalid_grant\"}");
            });

            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, "https://source.test/", CLIENT, ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("refused it: 400 invalid_grant"),
                    ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of("GET " + METADATA, TOKEN_REQUEST), requests.stream().map(Received::line).toList());
            Received token = requests.get(1);
            assertEquals("application/x-www-form-urlencoded", token.header("Content-Type"));
            String body = token.bodyText();
            assertTrue(GRANT_BODY.matcher(body).matches(), body);
        }
    }

    // a token endpoint that is down for a while (503) is tried again after the back-off, with a grant signed
    // anew: a new jti, never the same bytes twice
    @Test
    @Timeout(120)
    void thatATokenEndpointThatIsDownForAWhileIsTriedAgainWithANewGrant() throws Exception {
        ClosedSources.maskinporten().answerNext(503, 1);
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings().configure(BACKOFF, "PT0.01S");
            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, CLIENT, ""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        }

        grantedClaims(1);
        List<String> ids = ClosedSources.maskinporten().assertionIds();
        assertEquals(2, ids.size(), ids::toString);
        assertEquals(2, Set.copyOf(ids).size(), "a new jti for each attempt: " + ids);
    }

    // a token endpoint down for every attempt fails the login after three, each with a grant of its own
    @Test
    @Timeout(120)
    void thatATokenEndpointDownForEveryAttemptFailsTheLogin() throws Exception {
        ClosedSources.maskinporten().answerNext(503, 3);
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings().configure(BACKOFF, "PT0.01S");
            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, CLIENT, ""));
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("The login 'maskinporten' failed"),
                    ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().lines(), "the page is not sent");
        }

        assertEquals(List.of(), ClosedSources.maskinporten().grants());
        List<String> ids = ClosedSources.maskinporten().assertionIds();
        assertEquals(3, ids.size(), ids::toString);
        assertEquals(3, Set.copyOf(ids).size(), "a new jti for each attempt: " + ids);
    }

    // an issuer with a path: RFC 8414's metadata is at the host with the path after the well-known name; where there is
    // none (404 or 410), OpenID Connect's is after the issuer; the token type must be bearer
    @ParameterizedTest
    @Timeout(120)
    @ValueSource(ints = {404, 410})
    void thatAnIssuerWithoutRfc8414MetadataIsReadByOpenIdConnectDiscovery(int status) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).bind(BUNDLE, ISSUERS);
            engineCase.source().script(request -> switch (request.path()) {
                case OIDC -> Answer.json("{\"issuer\":"
                        + " \"https://source.test/tenant\", \"token_endpoint\": \"https://source.test/tenant/token\"}");
                case "/tenant/token" -> Answer.json("{\"access_token\": \"t-1\", \"token_type\": \"bearer\","
                        + " \"expires_in\": 120}");
                case "/page" -> Answer.json("{}");
                default -> Answer.json(status, "{}");
            });

            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, "https://source.test/tenant", CLIENT, ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET " + METADATA + "/tenant", "GET " + OIDC, "POST /tenant/token", "GET /page"),
                    engineCase.source().lines());
            assertEquals("Bearer t-1", engineCase.source().requests().getLast().header("Authorization"));
        }
    }

    // RFC 8414's metadata that fails otherwise (a 500, after its attempts) is the login's failure: OpenID Connect's is
    // not tried, since the issuer has metadata that could not be read
    @Test
    @Timeout(120)
    void thatMetadataThatFailsIsNotAReasonToTryOpenIdConnect() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).bind(BUNDLE, ISSUERS).configure(BACKOFF, "PT0.01S");
            engineCase.source().script(request -> switch (request.path()) {
                case OIDC -> Answer.json("{\"issuer\":"
                        + " \"https://source.test/tenant\", \"token_endpoint\": \"https://source.test/tenant/token\"}");
                default -> Answer.json(500, "{}");
            });

            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, "https://source.test/tenant", CLIENT, ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("could not be read"), ending.causes()::toString);
            String rfc8414 = "GET " + METADATA + "/tenant";
            assertEquals(List.of(rfc8414, rfc8414, rfc8414), engineCase.source().lines());
        }
    }

    // a token whose type is not bearer fails the login, and the run, without the token in the message
    @Test
    @Timeout(120)
    void thatATokenThatIsNotABearerTokenFailsTheLogin() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().certificates(scanDir).bind(BUNDLE, ISSUERS);
            engineCase.source().script(request -> switch (request.path()) {
                case METADATA -> Answer.json("{\"issuer\": \"https://source.test/\", \"token_endpoint\":"
                        + " \"https://source.test/token\"}");
                default -> Answer.json("{\"access_token\": \"s3cr3t-token\", \"token_type\": \"DPoP\"}");
            });

            Ending ending = engineCase.run(specification(CLIENT_ID_LINE, "https://source.test/", CLIENT, ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("The login 'maskinporten' failed"), causes);
            assertTrue(causes.contains("is not a bearer token"), causes);
            assertTrue(!causes.contains("s3cr3t-token"), causes);
        }
    }

    // Maskinporten refuses a claim Digdir does not list: dc sends what the text says, and the run fails
    @Test
    @Timeout(120)
    void thatAClaimMaskinportenDoesNotTakeIsRefused() throws Exception {
        assertEquals(WorkerStatus.FAILED, run(specification(CLIENT_ID_LINE, CLIENT, "claim tenant = \"t\"")).status());

        assertEquals(List.of(), ClosedSources.maskinporten().grants());
        List<String> refusals = ClosedSources.maskinporten().refusals();
        assertEquals(1, refusals.size(), "a refused grant is final: " + refusals);
        assertTrue(refusals.stream().allMatch(reason -> reason.contains("the claim tenant is not one Maskinporten"
                + " takes")), refusals::toString);
    }

    // a setting of the client id that is not set, or a name in a claim that holds nothing, fails the grant before it is
    // sent, with a message that names the field and the setting or the name
    @ParameterizedTest(name = "{0}")
    @Timeout(120)
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            logins.maskinporten.clientId             | setting 'absent' | claim consumer_org = "c"         | The setting 'absent'
            logins.maskinporten.claims[consumer_org] | "${clientId}"    | claim consumer_org = "${absent}" | The name absent
            """)
    void thatANullFailsTheGrantBeforeItIsSent(String field, String clientId, String claim, String what)
            throws Exception {
        Ending ending = run(specification(CLIENT_ID_LINE + "\n  parameter absent = setting 'absent'", clientId,
                claim));

        assertEquals(WorkerStatus.FAILED, ending.status());
        assertEquals("EvaluationException: " + what + " in " + field + (what.startsWith("The setting")
                        ? " is not set" : " is null") + ": a null cannot be written into a text",
                ending.causes().getLast(), ending.causes()::toString);
        assertEquals(List.of(), ClosedSources.maskinporten().grants());
        assertEquals(List.of(), ClosedSources.maskinporten().refusals());
    }

    // as the examples have it: the client id is a setting
    @Test
    @Timeout(120)
    void thatADeclaredSettingIsRead() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings().configure("spec.maskinporten.clientId", OTHER_CLIENT_ID);
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(specification("", "setting 'maskinporten.clientId'", ""))
                    .status());
        }

        assertEquals(OTHER_CLIENT_ID, grantedClaims(1).getFirst().get(ISS));
    }

    // a parameter a task gives is a value: it wins over the specification's default and is never filled in, so the
    // client id is its text
    @Test
    @Timeout(120)
    void thatAVariableGivenToTheWorkerIsNotEvaluated() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings()
                    .configure("spec.worker.clientId", OTHER_CLIENT_ID)
                    .parameter("clientId", "${worker}");
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(specification(CLIENT_ID_LINE, CLIENT, "")).status());
        }

        assertEquals("${worker}", grantedClaims(1).getFirst().get(ISS));
    }

    // a parameter a task gives is never read as a text either: a text with a ${ that is not a placeholder does not
    // refuse the worker, and the client id is that text
    @Test
    @Timeout(120)
    void thatAVariableGivenToTheWorkerThatWouldNotParseIsSentAsItIs() throws Exception {
        try (EngineCase engineCase = grantCase()) {
            engineCase.settings().parameter("clientId", "${worker +}");
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(specification(CLIENT_ID_LINE, CLIENT, "")).status());
        }

        assertEquals("${worker +}", grantedClaims(1).getFirst().get(ISS));
    }
}
