package io.descoped.dc.simulator.maskinporten;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.simulator.SourceExchange;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the simulated Maskinporten serves and refuses, as Digdir documents it: the metadata of each environment, a 404
 * for the old path and a request of no environment of it, and the claims of a grant it refuses (an unknown claim, a
 * lifetime over 120 seconds, an aud that is not the issuer). The engine's grants, signed, are in data-collector-core's
 * JwtGrantPinsTest; the claims are checked here as the endpoint checks them after the signature. Each environment is
 * served on the kit's host under a name of its own, which tells the issuer its origin, as a case does.
 */
class MaskinportenIssuerTest {

    static final String TEST = "test.maskinporten.no";
    static final String ISSUER = MaskinportenIssuer.issuer(TEST);
    static final long NOW = 1_800_000_000L;

    final MaskinportenIssuer maskinporten = new MaskinportenIssuer();
    final SourceHost host = SourceHost.start();

    MaskinportenIssuerTest() {
        for (String environment : MaskinportenIssuer.ENVIRONMENTS) {
            host.serve(name(environment), exchange -> maskinporten.serve(new Origin(exchange,
                    "https://" + environment)));
        }
        host.serve("elsewhere", exchange -> maskinporten.serve(new Origin(exchange, "https://ver2.maskinporten.no")));
    }

    @AfterEach
    void close() {
        host.close();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String environment, String path) {
        return HttpRequest.newBuilder(URI.create(host.url(name(environment)) + path));
    }

    // the name an environment is served under on the host, which takes no dots
    static String name(String environment) {
        return environment.replace('.', '-');
    }

    // each environment serves its metadata: its issuer, exactly, and its token endpoint under it
    @Test
    void thatEachEnvironmentServesItsMetadata() throws Exception {
        assertEquals(List.of("https://maskinporten.no", "https://test.maskinporten.no"), maskinporten.origins());
        for (String environment : MaskinportenIssuer.ENVIRONMENTS) {
            HttpResponse<String> response = send(request(environment, "/.well-known/oauth-authorization-server")
                    .GET());
            assertEquals(200, response.statusCode(), response::body);
            Map<?, ?> metadata = new ObjectMapper().readValue(response.body(), Map.class);
            assertEquals("https://" + environment + "/", metadata.get("issuer"));
            assertEquals("https://" + environment + "/token", metadata.get("token_endpoint"));
            assertEquals(List.of(MaskinportenIssuer.GRANT_TYPE), metadata.get("grant_types_supported"));
        }
        assertEquals(List.of(), maskinporten.refusals());
    }

    // the old host, ver2, and the old path, /token/v1/token, are not Maskinporten's any more: 404, and the reason kept
    @Test
    void thatTheOldHostAndTheOldPathAreNotFound() throws Exception {
        String form = "grant_type=" + MaskinportenIssuer.GRANT_TYPE + "&assertion=a.b.c";
        assertEquals(404, send(request("elsewhere", "/token").POST(HttpRequest.BodyPublishers.ofString(form)))
                .statusCode());
        assertEquals(404, send(request(TEST, "/token/v1/token").POST(HttpRequest.BodyPublishers.ofString(form)))
                .statusCode());
        assertEquals(List.of("the origin https://ver2.maskinporten.no is not Maskinporten's",
                "no endpoint at /token/v1/token of " + ISSUER), maskinporten.refusals());
    }

    // a grant that is not a signed JWT is refused with 400 and Digdir's error
    @Test
    void thatAnAssertionThatIsNotAJwtIsRefused() throws Exception {
        HttpResponse<String> response = send(request(TEST, "/token")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=" + MaskinportenIssuer.GRANT_TYPE
                        + "&assertion=not-a-jwt")));
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("\"error\":\"invalid_grant\""), response::body);
        assertEquals(List.of("the assertion is not a signed JWT"), maskinporten.refusals());
        assertEquals(List.of("null"), maskinporten.assertionIds());
    }

    // a token the test gives is one the issuer knows the scope of, and an endpoint that is down answers before it
    // reads the grant
    @Test
    void thatAnIssuedTokenHasItsScopeAndAnEndpointThatIsDownAnswersFirst() throws Exception {
        maskinporten.issue("given", "a:b");
        assertEquals(Optional.of("a:b"), maskinporten.scopeOf("Bearer given"));
        assertEquals(Optional.empty(), maskinporten.scopeOf("Bearer other"));
        assertEquals(Optional.empty(), maskinporten.scopeOf(null));

        maskinporten.answerNext(503, 1);
        HttpResponse<String> response = send(request(TEST, "/token")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=" + MaskinportenIssuer.GRANT_TYPE
                        + "&assertion=a.b.c")));
        assertEquals(503, response.statusCode());
        assertTrue(response.body().contains("temporarily_unavailable"), response::body);
        assertEquals(List.of(), maskinporten.grants());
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
        return assertThrows(MaskinportenIssuer.Refusal.class, () -> MaskinportenIssuer.verifyClaims(claims, NOW,
                ISSUER)).getMessage();
    }

    @Test
    void thatTheClaimsDcSendsAreTaken() throws Exception {
        Map<String, Object> claims = claims();
        claims.put("resource", List.of("https://one.example/", "https://two.example/"));
        claims.put("consumer_org", "999999999");
        MaskinportenIssuer.verifyClaims(claims, NOW, ISSUER);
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
        MaskinportenIssuer.verifyClaims(claims, NOW, ISSUER);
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

    // a request of the host for one origin, as a case of the kit tells the source
    private record Origin(SourceExchange exchange, String origin) implements SourceExchange {

        @Override
        public String method() {
            return exchange.method();
        }

        @Override
        public String target() {
            return exchange.target();
        }

        @Override
        public Map<String, List<String>> headers() {
            return exchange.headers();
        }

        @Override
        public byte[] body() {
            return exchange.body();
        }

        @Override
        public boolean closedByTheClient() {
            return exchange.closedByTheClient();
        }

        @Override
        public void answer(int status, Map<String, List<String>> headers, byte[] body) throws IOException {
            exchange.answer(status, headers, body);
        }

        @Override
        public OutputStream stream(int status, Map<String, List<String>> headers) throws IOException {
            return exchange.stream(status, headers);
        }

        @Override
        public void abort() {
            exchange.abort();
        }
    }
}
