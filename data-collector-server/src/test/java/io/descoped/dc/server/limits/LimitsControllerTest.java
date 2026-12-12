package io.descoped.dc.server.limits;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code GET /limits}, {@code GET /limits/<host>} and {@code DELETE /limits/<host>}: the host limiter the server's tasks
 * share. A task whose text says that an answer under 100 KB is a block page meets one on the event feed of dc's tests
 * ({@code EventFeed}, as {@code localhost}, a host no other test of the server sends to), so the limiter holds a block
 * for the host; the operator sees it, and clears it once.
 */
@ExtendWith(TestServerExtension.class)
class LimitsControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> names(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static final List<String> FIELDS = List.of("host", "limit", "inFlight", "waiting", "spacingMillis",
            "pauseMillis", "block", "tasks", "tasksEnded", "ceiling", "stored", "share", "instances", "fallback",
            "shared", "egress", "storeRead", "budgets");

    // the feed's URL as localhost
    private String localhost(String path) {
        return EventFeed.url(feed, path).replace("://127.0.0.1:", "://localhost:");
    }

    private JsonNode awaitBlock() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            ResponseHelper<String> host = client.get("/limits/localhost");
            if (host.response().statusCode() == 200 && !json(host.body()).get("block").isNull()) {
                return json(host.body());
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
        }
        throw new AssertionError("the limiter holds no block for localhost");
    }

    @Test
    @Timeout(60)
    void thatAHostIsShownAndItsBlockClearedOnce() {
        assertEquals(404, client.get("/limits/nowhere.test").response().statusCode());
        assertEquals(404, client.delete("/limits/nowhere.test").response().statusCode());

        client.put("/tasks", """
                specification limits-block "a block page" {
                  uses api 1, jq 1
                  topic "limits-block"
                  source "%s" {
                    limits {
                      blocked when body under 100 KB
                    }
                  }

                  get list "/api/events?position=1&pageSize=1" {
                  }
                }
                """.formatted(localhost(""))).expect201Created();

        JsonNode host = awaitBlock();
        assertEquals(FIELDS, names(host));
        assertEquals("localhost", host.get("host").textValue());
        assertTrue(host.get("share").isNull(), "the server's own store is not shared: it holds the whole budget");
        assertEquals(1, host.get("instances").intValue(), "this instance alone");
        assertEquals(0, host.get("budgets").size(), "the text declares no budget");
        assertFalse(host.get("fallback").booleanValue());
        assertFalse(host.get("shared").booleanValue(), "the server's own store is used by this instance alone");
        assertTrue(host.get("egress").isNull());
        assertTrue(host.get("storeRead").isNull());
        assertEquals("BLOCKED", host.get("block").get("why").textValue());
        assertEquals(1, host.get("block").get("count").intValue());
        assertTrue(host.get("block").get("endsInMillis").longValue() > 0);

        JsonNode hosts = json(client.get("/limits").expect200Ok().body());
        assertEquals(List.of("hosts"), names(hosts));
        List<String> listed = new ArrayList<>();
        hosts.get("hosts").forEach(each -> listed.add(each.get("host").textValue()));
        assertTrue(listed.contains("localhost"), listed::toString);
        assertFalse(hosts.toString().contains("/api/events"), "no URL");

        JsonNode cleared = json(client.delete("/limits/localhost").expect200Ok().body());
        assertEquals(FIELDS, names(cleared));
        assertTrue(cleared.get("block").isNull(), cleared::toString);
        assertTrue(json(client.get("/limits/localhost").expect200Ok().body()).get("block").isNull());

        ResponseHelper<String> again = client.delete("/limits/localhost");
        assertEquals(409, again.response().statusCode(), again.body());
        assertEquals("The host has no block or hold in force", json(again.body()).get("message").textValue());
    }

    @Test
    void thatAnotherMethodOrPathIsABadRequest() {
        assertEquals(400, client.delete("/limits").response().statusCode());
        assertEquals(400, client.put("/limits/localhost").response().statusCode());
        assertEquals(400, client.get("/limits/localhost/more").response().statusCode());
    }

    // every endpoint requires authentication: /limits too
    @Test
    @Timeout(60)
    void thatTheLimitsNeedAuthentication() throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            for (String method : List.of("GET", "DELETE")) {
                HttpRequest request = HttpRequest.newBuilder(URI.create(server.testURL("/limits/localhost")))
                        .method(method, HttpRequest.BodyPublishers.noBody()).build();
                HttpResponse<String> answer = http.send(request, HttpResponse.BodyHandlers.ofString());
                assertEquals(401, answer.statusCode(), method);
            }
        }
    }
}
