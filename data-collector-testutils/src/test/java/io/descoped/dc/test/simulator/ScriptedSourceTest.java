package io.descoped.dc.test.simulator;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the scripted source answers and what it keeps of each request, which the engine tests written as text rely on:
 * the answer of the script, the count of a request line's repeats, a request held until the test releases it, a
 * delay, and the number of requests in flight. A plain client, because TestClient adds the test server's own
 * Authorization header.
 */
@ExtendWith(TestServerExtension.class)
class ScriptedSourceTest {

    static final String HELD = "/held";

    @Inject
    TestServer testServer;

    @BeforeEach
    @AfterEach
    void reset() {
        Simulator.scripted().reset();
    }

    URI uri(String target) {
        return URI.create(Simulator.baseURL(testServer, ScriptedSource.NAME) + target);
    }

    static CompletableFuture<HttpResponse<String>> send(HttpClient client, HttpRequest request) {
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    // a GET is refused the first two times and answered the third; a POST gets its body back. The record keeps the
    // method, the target, a header, the body and the repeat of each
    @Test
    @Timeout(60)
    void thatTheScriptAnswersEachRequestAndTheSourceKeepsIt() throws Exception {
        Simulator.scripted().script(request -> {
            if ("POST".equals(request.method())) {
                return Answer.text(201, request.bodyText());
            }
            return request.repeat() < 2 ? Answer.json(404, "{}") : Answer.json("{\"page\": \"" + request.query("page") + "\"}");
        });
        URI items = uri("/items?page=a%20b");
        try (HttpClient client = HttpClient.newHttpClient()) {
            List<Integer> statuses = new ArrayList<>();
            HttpResponse<String> got = null;
            for (int n = 0; n < 3; n++) {
                got = send(client, HttpRequest.newBuilder(items).GET().build()).get(20, TimeUnit.SECONDS);
                statuses.add(got.statusCode());
            }
            HttpResponse<String> posted = send(client, HttpRequest.newBuilder(items)
                    .header("X-Case", "four")
                    .POST(HttpRequest.BodyPublishers.ofString("a body")).build()).get(20, TimeUnit.SECONDS);

            assertEquals(List.of(404, 404, 200), statuses);
            assertEquals("{\"page\": \"a b\"}", got.body());
            assertEquals(201, posted.statusCode());
            assertEquals("a body", posted.body());
        }
        List<Received> requests = Simulator.scripted().requests();
        String get = "GET /items?page=a%20b";
        assertEquals(List.of(get, get, get, "POST /items?page=a%20b"), Simulator.scripted().lines());
        assertEquals(List.of(0, 1, 2, 0), requests.stream().map(Received::repeat).toList());
        assertEquals("/items", requests.get(3).path());
        assertEquals("four", requests.get(3).header("x-case"));
        assertEquals("a body", requests.get(3).bodyText());
    }

    // a held request is in flight until it is released, and a delayed one until its delay has passed
    @Test
    @Timeout(60)
    void thatAHeldOrDelayedRequestIsInFlight() throws Exception {
        Simulator.scripted().script(request -> HELD.equals(request.path())
                ? Answer.json("{}")
                : Answer.json("{}").after(Duration.ofMillis(200)));
        ScriptedSource.Hold hold = Simulator.scripted().hold("GET", HELD);
        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> held = send(client, HttpRequest.newBuilder(uri(HELD)).GET().build());
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the held request has come");
            long sent = System.nanoTime();
            HttpResponse<String> delayed = send(client, HttpRequest.newBuilder(uri("/delayed")).GET().build()).get(20, TimeUnit.SECONDS);
            assertTrue(System.nanoTime() - sent >= TimeUnit.MILLISECONDS.toNanos(200), "the answer comes after its delay");
            assertFalse(held.isDone(), "the held request is not answered");
            hold.release();
            assertEquals(200, held.get(20, TimeUnit.SECONDS).statusCode());
            assertEquals(200, delayed.statusCode());
        }
        List<Received> requests = Simulator.scripted().requests();
        assertEquals(List.of(1, 2), requests.stream().map(Received::inFlight).toList());
        assertEquals(2, Simulator.scripted().maxInFlight());
        assertTrue(Duration.between(requests.get(0).at(), requests.get(1).at()).compareTo(Duration.ZERO) >= 0, "in the order they came");
    }
}
