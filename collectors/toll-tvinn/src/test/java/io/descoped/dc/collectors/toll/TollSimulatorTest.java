package io.descoped.dc.collectors.toll;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated Toll feed that the golden runs do not reach: a refused token, an unknown marker, a bad
 * limit and a wrong path, and the empty page at the head of the feed, which has no link forward. A plain client,
 * because TestClient adds the test server's own Authorization header to every request.
 */
@ExtendWith(TestServerExtension.class)
class TollSimulatorTest {

    static final String FEED = "/simulated/toll/api/declaration/declaration-clearance-feed/atom";

    @Inject
    TestServer testServer;

    HttpResponse<String> get(String uri, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(testServer.testURL(uri))).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void thatAPageLinksForwardAndTheHeadDoesNot() throws Exception {
        HttpResponse<String> first = get(FEED + "?marker=last&limit=50&direction=forward");
        assertEquals(200, first.statusCode());
        assertTrue(first.body().contains("rel=\"previous\""));
        HttpResponse<String> head = get(FEED + "?marker=" + TollSimulator.id(TollSimulator.ENTRIES - 1) + "&limit=10&direction=forward");
        assertEquals(200, head.statusCode());
        assertFalse(head.body().contains("<entry>"));
        assertFalse(head.body().contains("rel=\"previous\""));
    }

    @Test
    void thatABadRequestIsRefused() throws Exception {
        assertEquals(401, get(FEED + "?marker=last&limit=10", "Authorization", "Bearer not-a-simulated-token").statusCode());
        assertEquals(404, get(FEED + "?marker=urn:uuid:unknown&limit=10").statusCode());
        assertEquals(400, get(FEED + "?marker=last&limit=ten").statusCode());
        assertEquals(400, get(FEED + "?marker=last&limit=0").statusCode());
        assertEquals(404, get("/simulated/toll/api/other").statusCode());
        assertEquals(404, get("/simulated/nothing/here").statusCode());
    }
}
