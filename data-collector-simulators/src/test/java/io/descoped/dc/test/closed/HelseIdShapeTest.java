package io.descoped.dc.test.closed;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.Simulator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The scripted issuer given HelseID's shape: its metadata, a change of the metadata after it, and a token request
 * without a DPoP proof. dc's logins against it are in data-collector-core's OAuthBoundTest and the samples'
 * JourneyOAuthTest.
 */
@ExtendWith(TestServerExtension.class)
class HelseIdShapeTest {

    @Inject
    TestServer testServer;

    @BeforeEach
    void shape() {
        Simulator.oauth().reset();
        HelseIdShape.apply(Simulator.oauth());
    }

    @AfterEach
    void forget() {
        Simulator.oauth().reset();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(testServer.testURL("/simulated/oauth" + path)));
    }

    Map<?, ?> metadata() throws Exception {
        return new ObjectMapper().readValue(send(request("/.well-known/openid-configuration").GET()).body(),
                Map.class);
    }

    @Test
    void thatTheMetadataIsOfTheShapeAlsoAfterAChange() throws Exception {
        Simulator.oauth().metadata(served -> {
            served.put("dpop_signing_alg_values_supported", List.of("ES256"));
            return served;
        });

        Map<?, ?> metadata = metadata();

        assertEquals(List.of("private_key_jwt"), metadata.get("token_endpoint_auth_methods_supported"));
        assertEquals(List.of("PS256", "ES256", "EdDSA"),
                metadata.get("token_endpoint_auth_signing_alg_values_supported"));
        assertEquals(List.of("client_credentials", "refresh_token", "authorization_code"),
                metadata.get("grant_types_supported"));
        assertEquals(List.of("ES256"), metadata.get("dpop_signing_alg_values_supported"));
    }

    @Test
    void thatATokenRequestWithoutADpopProofIsRefused() throws Exception {
        HttpResponse<String> answer = send(request("/token")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials")));

        assertEquals(400, answer.statusCode(), answer::body);
        assertTrue(answer.body().contains("dpop"), answer::body);
    }
}
