package io.descoped.dc.collectors.altinn3;

import io.descoped.dc.test.closed.ClosedSources;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The refusals of the simulated Altinn that the golden run does not reach. A plain client, because TestClient adds
 * the test server's own Authorization header.
 */
@ExtendWith(TestServerExtension.class)
class AltinnSimulatorTest {

    static final String BASE = "/simulated/altinn";

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        ClosedSources.maskinporten().reset();
        AltinnSources.altinn().reset();
    }

    int status(String uri, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(testServer.testURL(BASE + uri))).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
        }
    }

    @Test
    void thatOnlyIssuedTokensAreTaken() throws Exception {
        assertEquals(401, status(AltinnSimulator.EXCHANGE));
        assertEquals(401, status(AltinnSimulator.EXCHANGE, "Authorization", "Bearer not-from-maskinporten"));
        ClosedSources.maskinporten().issue("write-only", "altinn:serviceowner/instances.write");
        assertEquals(401, status(AltinnSimulator.EXCHANGE, "Authorization", "Bearer write-only"), "a token without instances.read");
        ClosedSources.maskinporten().issue("read", AltinnSimulator.SCOPE_READ);
        assertEquals(200, status(AltinnSimulator.EXCHANGE, "Authorization", "Bearer read"));
        assertEquals(401, status(AltinnSimulator.INSTANCES_PATH + "?org=ssb&appId=" + AltinnSimulator.APP_ID));
        assertEquals(401, status(AltinnSimulator.INSTANCES_PATH + "?org=ssb&appId=" + AltinnSimulator.APP_ID,
                "Authorization", "Bearer " + AltinnSimulator.TOKEN_PREFIX + "made-up"));
    }

    @Test
    void thatStorageRefusesBadQueriesAndUnknownData() throws Exception {
        AltinnSources.altinn().issue("test-token");
        String[] auth = {"Authorization", "Bearer test-token"};
        assertEquals(200, status(AltinnSimulator.INSTANCES_PATH + "?org=ssb&appId=" + AltinnSimulator.APP_ID, auth));
        assertEquals(400, status(AltinnSimulator.INSTANCES_PATH + "?org=ssb", auth));
        assertEquals(403, status(AltinnSimulator.INSTANCES_PATH + "?org=skatt&appId=skatt/app", auth));
        String instance = AltinnSimulator.partyId(0) + "/" + AltinnSimulator.guid("instance", 0);
        assertEquals(200, status(AltinnSimulator.INSTANCES_PATH + "/" + instance + "/data/" + AltinnSimulator.guid("form", 0), auth));
        assertEquals(404, status(AltinnSimulator.INSTANCES_PATH + "/" + instance + "/data/" + AltinnSimulator.guid("form", 1), auth));
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertEquals(405, client.send(HttpRequest.newBuilder(URI.create(testServer.testURL(BASE + AltinnSimulator.INSTANCES_PATH)))
                    .DELETE().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        }
    }
}
