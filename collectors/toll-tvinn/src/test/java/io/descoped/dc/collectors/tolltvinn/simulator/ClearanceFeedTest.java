package io.descoped.dc.collectors.tolltvinn.simulator;

import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated clearance feed that the golden runs do not reach: a token Maskinporten did not issue
 * for the feed's scope, an unknown marker, a bad limit and a wrong path, and the empty page at the head of the feed,
 * which has no link forward. The feed is served on the kit's host, and asked with a plain client.
 */
class ClearanceFeedTest {

    final MaskinportenIssuer maskinporten = new MaskinportenIssuer();
    final ClearanceFeed feed = new ClearanceFeed("https://feed.example.com", maskinporten);
    final SourceHost host = SourceHost.start().serve("feed", feed);

    @AfterEach
    void close() {
        host.close();
    }

    HttpResponse<String> get(String target, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(host.url("feed") + target)).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void thatAPageLinksForwardAndTheHeadDoesNot() throws Exception {
        HttpResponse<String> first = get(ClearanceFeed.FEED_PATH + "?marker=last&limit=50&direction=forward");
        assertEquals(200, first.statusCode());
        assertTrue(first.body().contains("rel=\"previous\""));
        assertTrue(first.body().contains("<link href=\"https://feed.example.com" + ClearanceFeed.FEED_PATH),
                "links name the feed's origin");
        HttpResponse<String> head = get(ClearanceFeed.FEED_PATH + "?marker="
                + ClearanceFeed.id(ClearanceFeed.ENTRIES - 1) + "&limit=10&direction=forward");
        assertEquals(200, head.statusCode());
        assertFalse(head.body().contains("<entry>"));
        assertFalse(head.body().contains("rel=\"previous\""));
    }

    @Test
    void thatOnlyATokenOfTheFeedsScopeIsTaken() throws Exception {
        maskinporten.issue("of-the-feed", "toll:declaration/clearance/feed.read other:scope");
        maskinporten.issue("of-another", "other:scope");
        String page = ClearanceFeed.FEED_PATH + "?marker=last&limit=10";
        assertEquals(200, get(page, "Authorization", "Bearer of-the-feed").statusCode());
        assertEquals(401, get(page, "Authorization", "Bearer of-another").statusCode());
        assertEquals(401, get(page, "Authorization", "Bearer not-a-simulated-token").statusCode());
    }

    @Test
    void thatABadRequestIsRefused() throws Exception {
        assertEquals(404, get(ClearanceFeed.FEED_PATH + "?marker=urn:uuid:unknown&limit=10").statusCode());
        assertEquals(400, get(ClearanceFeed.FEED_PATH + "?marker=last&limit=ten").statusCode());
        assertEquals(400, get(ClearanceFeed.FEED_PATH + "?marker=last&limit=0").statusCode());
        assertEquals(404, get("/api/other").statusCode());
        assertEquals(4, feed.requests().size(), "each request is kept");
    }
}
