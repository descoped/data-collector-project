package io.descoped.dc.test.closed;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the simulated Maskinporten serves and refuses, as Digdir documents it: the metadata of each environment, a 404
 * for the old host and the old path, and the claims of a grant it refuses (an unknown claim, a lifetime over 120
 * seconds, an aud that is not the issuer). The engine's grants, signed, are in data-collector-core's JwtGrantPinTest;
 * the claims are checked here as the endpoint checks them after the signature. A plain client, because TestClient
 * adds the test server's own Authorization header.
 */
@ExtendWith(TestServerExtension.class)
class MaskinportenSimulatorTest {

    static final String BASE = "/simulated/maskinporten";
    static final String TEST = "test.maskinporten.no";
    static final String ISSUER = MaskinportenSimulator.issuer(TEST);
    static final long NOW = 1_800_000_000L;

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        ClosedSources.maskinporten().reset();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(testServer.testURL(BASE + path)));
    }

    // each environment serves its metadata: its issuer, exactly, and its token endpoint under it
    @Test
    void thatEachEnvironmentServesItsMetadata() throws Exception {
        for (String host : MaskinportenSimulator.ENVIRONMENTS) {
            HttpResponse<String> response = send(request("/" + host + "/.well-known/oauth-authorization-server").GET());
            assertEquals(200, response.statusCode(), response::body);
            Map<?, ?> metadata = new ObjectMapper().readValue(response.body(), Map.class);
            assertEquals("https://" + host + "/", metadata.get("issuer"));
            assertEquals("https://" + host + "/token", metadata.get("token_endpoint"));
            assertEquals(List.of(MaskinportenSimulator.GRANT_TYPE), metadata.get("grant_types_supported"));
        }
        assertEquals(List.of(), ClosedSources.maskinporten().refusals());
    }

    // the old host, ver2, and the old path, /token/v1/token, are not Maskinporten's any more: 404, and the reason kept
    @Test
    void thatTheOldHostAndTheOldPathAreNotFound() throws Exception {
        String form = "grant_type=" + MaskinportenSimulator.GRANT_TYPE + "&assertion=a.b.c";
        assertEquals(404, send(request("/ver2.maskinporten.no/token").POST(HttpRequest.BodyPublishers.ofString(form)))
                .statusCode());
        assertEquals(404, send(request("/" + TEST + "/token/v1/token").POST(HttpRequest.BodyPublishers.ofString(form)))
                .statusCode());
        assertEquals(List.of("the host ver2.maskinporten.no is not Maskinporten's",
                "no endpoint at /token/v1/token of " + ISSUER), ClosedSources.maskinporten().refusals());
    }

    // a grant that is not a signed JWT is refused with 400 and Digdir's error
    @Test
    void thatAnAssertionThatIsNotAJwtIsRefused() throws Exception {
        HttpResponse<String> response = send(request("/" + TEST + "/token")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=" + MaskinportenSimulator.GRANT_TYPE
                        + "&assertion=not-a-jwt")));
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("\"error\":\"invalid_grant\""), response::body);
        assertEquals(List.of("the assertion is not a signed JWT"), ClosedSources.maskinporten().refusals());
    }

    static Map<String, Object> claims() {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("aud", ISSUER);
        claims.put("iss", "client");
        claims.put("scope", "a:b");
        claims.put("iat", NOW);
        claims.put("exp", NOW + 60);
        claims.put("jti", "id");
        return claims;
    }

    static String refusal(Map<String, Object> claims) {
        return assertThrows(MaskinportenSimulator.Refusal.class, () -> MaskinportenSimulator.verifyClaims(claims, NOW,
                ISSUER)).getMessage();
    }

    @Test
    void thatTheClaimsDcSendsAreTaken() throws Exception {
        Map<String, Object> claims = claims();
        claims.put("resource", List.of("https://one.example/", "https://two.example/"));
        claims.put("consumer_org", "999999999");
        MaskinportenSimulator.verifyClaims(claims, NOW, ISSUER);
    }

    @Test
    void thatAClaimDigdirDoesNotListIsRefused() {
        Map<String, Object> claims = claims();
        claims.put("tenant", "t");
        assertEquals("Invalid assertion: the claim tenant is not one Maskinporten takes", refusal(claims));
    }

    @Test
    void thatALifetimeOver120SecondsIsRefused() throws Exception {
        Map<String, Object> claims = claims();
        claims.put("exp", NOW + 120);
        MaskinportenSimulator.verifyClaims(claims, NOW, ISSUER);
        claims.put("exp", NOW + 121);
        assertEquals("exp is more than 120 seconds after iat", refusal(claims));
    }

    @Test
    void thatAnAudienceThatIsNotTheIssuerIsRefused() {
        for (Object audience : List.of("https://ver2.maskinporten.no/", "https://test.maskinporten.no",
                "https://maskinporten.no/", List.of(ISSUER, "https://other.example/"))) {
            Map<String, Object> claims = claims();
            claims.put("aud", audience);
            assertEquals("aud must be " + ISSUER, refusal(claims), audience::toString);
        }
    }
}
