package io.descoped.dc.testkit.simulator;

import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The host of simulated sources serves each source under its name, as the source answers: its status, content type,
 * headers (a Date of its own among them) and body; it keeps a held request back while it answers others, and gives a
 * name it does not serve 404.
 */
class SourceHostTest {

    private static HttpResponse<String> send(HttpClient client, String url, String method, String body)
            throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(url))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void thatASourceAnswersUnderItsName() throws IOException, InterruptedException {
        ScriptedSource source = new ScriptedSource();
        source.script(request -> Answer.json("{\"page\": \"" + request.query("page") + "\"}"));
        source.answerHeaders(_ -> Map.of("Date", "Mon, 01 Jun 2026 10:00:00 GMT", "ETag", "\"1\""));
        try (SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source);
             HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = send(client, host.url(ScriptedSource.NAME) + "/items?page=a%20b", "POST",
                    "sent");

            assertEquals(200, answer.statusCode());
            assertEquals("{\"page\": \"a b\"}", answer.body());
            assertEquals("application/json", answer.headers().firstValue("Content-Type").orElseThrow());
            assertEquals("Mon, 01 Jun 2026 10:00:00 GMT", answer.headers().firstValue("Date").orElseThrow());
            assertEquals("\"1\"", answer.headers().firstValue("ETag").orElseThrow());
            assertEquals(List.of("POST /items?page=a%20b"), source.lines());
            assertEquals("sent", source.requests().getFirst().bodyText());
            assertEquals("https://api.test=" + host.url(ScriptedSource.NAME),
                    host.mapping("https://api.test", ScriptedSource.NAME));

            assertEquals(404, send(client, host.url("other") + "/items", "GET", null).statusCode());
        }
    }

    // what a connector's simulator answers besides a whole answer: none, a header twice, a body that trickles, and one
    // cut short
    @Test
    void thatAnAnswerIsGivenAsTheScriptSays() throws IOException, InterruptedException {
        ScriptedSource source = new ScriptedSource();
        source.script(request -> switch (request.target()) {
            case "/none" -> Answer.noAnswer();
            case "/cookies" -> Answer.text(200, "ok").header("Set-Cookie", "a=1").header("Set-Cookie", "b=2");
            case "/trickle" -> Answer.text(200, "abcdef").chunked(2, Duration.ofMillis(60));
            default -> Answer.text(200, "abcdef").cutShortAfter(3);
        });
        try (SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source);
             HttpClient client = HttpClient.newHttpClient()) {
            String base = host.url(ScriptedSource.NAME);
            assertThrows(IOException.class, () -> send(client, base + "/none", "GET", null));
            assertEquals(List.of("a=1", "b=2"),
                    send(client, base + "/cookies", "GET", null).headers().allValues("Set-Cookie"));
            long started = System.nanoTime();
            assertEquals("abcdef", send(client, base + "/trickle", "GET", null).body());
            assertTrue(System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(120), "the body trickles");
            assertThrows(IOException.class, () -> send(client, base + "/cut", "GET", null));
            // the JDK's client asks again once after a connection that ends without an answer
            assertTrue(source.lines().containsAll(List.of("GET /none", "GET /cookies", "GET /trickle", "GET /cut")),
                    source.lines()::toString);
        }
    }

    @Test
    void thatAHeldRequestWaitsWhileOthersAreAnswered() throws Exception {
        ScriptedSource source = new ScriptedSource();
        source.script(_ -> Answer.text(200, "ok"));
        ScriptedSource.Hold hold = source.hold("GET", "/slow");
        try (SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source);
             HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> slow = client.sendAsync(HttpRequest.newBuilder(
                    URI.create(host.url(ScriptedSource.NAME) + "/slow")).build(), HttpResponse.BodyHandlers.ofString());
            assertTrue(hold.awaitArrived(10, TimeUnit.SECONDS));

            assertEquals("ok", send(client, host.url(ScriptedSource.NAME) + "/fast", "GET", null).body());
            assertFalse(slow.isDone());
            assertEquals(2, source.maxInFlight());

            hold.release();
            assertEquals("ok", slow.get(10, TimeUnit.SECONDS).body());
            assertEquals(List.of(), source.abandoned());
        }
    }
}
