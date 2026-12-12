package io.descoped.dc.testkit.simulator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A recording answers each request line with its recorded answers in order, the last again once they are used, a
 * request it has no answer for 404 as a miss; it holds a line back when told, and starts over when reset.
 */
class RecordedSourceTest {

    static final String RECORDING = """
            [
              {"method": "GET", "target": "/items?page=0", "status": 200,
               "headers": {"Content-Type": ["application/json"], "ETag": ["\\"0\\""]}, "body": "page-0.json"},
              {"method": "GET", "target": "/items?page=1", "status": 503, "headers": {}, "body": null},
              {"method": "GET", "target": "/items?page=1", "status": 200,
               "headers": {"Content-Type": ["application/json"]}, "body": "page-1.json"}
            ]
            """;

    static RecordedSource recording(Path folder) throws IOException {
        Files.writeString(folder.resolve(RecordedSource.RECORDING), RECORDING);
        Files.writeString(folder.resolve("page-0.json"), "{\"items\": [1, 2]}");
        Files.writeString(folder.resolve("page-1.json"), "{\"items\": [3]}");
        return RecordedSource.of(folder, "https://api.example.test");
    }

    static HttpResponse<String> get(HttpClient client, String url) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void eachLineIsAnsweredInOrderAndAMissIs404(@TempDir Path folder) throws IOException, InterruptedException {
        RecordedSource source = recording(folder);
        assertEquals(List.of("https://api.example.test"), source.origins());
        try (SourceHost host = SourceHost.start().serve("recorded", source);
             HttpClient client = HttpClient.newHttpClient()) {
            String base = host.url("recorded");
            HttpResponse<String> first = get(client, base + "/items?page=0");
            assertEquals(200, first.statusCode());
            assertEquals("{\"items\": [1, 2]}", first.body());
            assertEquals("\"0\"", first.headers().firstValue("ETag").orElseThrow());

            assertEquals(503, get(client, base + "/items?page=1").statusCode());
            assertEquals("{\"items\": [3]}", get(client, base + "/items?page=1").body());
            assertEquals("{\"items\": [3]}", get(client, base + "/items?page=1").body(), "the last answer again");
            assertEquals(404, get(client, base + "/items?page=2").statusCode());

            assertEquals(List.of("GET /items?page=0", "GET /items?page=1", "GET /items?page=1", "GET /items?page=1",
                    "MISS GET /items?page=2"), source.requests());
            assertEquals(List.of("GET /items?page=2"), source.misses());

            source.reset();
            assertEquals(List.of(), source.requests());
            assertEquals(503, get(client, base + "/items?page=1").statusCode(), "a reset starts from the first");
        }
    }

    @Test
    void aHeldLineWaitsUntilItIsReleased(@TempDir Path folder) throws Exception {
        RecordedSource source = recording(folder);
        ScriptedSource.Hold hold = source.hold("GET", "/items?page=0");
        try (SourceHost host = SourceHost.start().serve("recorded", source);
             HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> held = client.sendAsync(
                    HttpRequest.newBuilder(URI.create(host.url("recorded") + "/items?page=0")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS));
            assertEquals(List.of("GET /items?page=0"), source.requests(), "listed while it is held");
            assertFalse(held.isDone());
            assertEquals(503, get(client, host.url("recorded") + "/items?page=1").statusCode(), "others go on");

            hold.release();
            assertEquals(200, held.get(20, TimeUnit.SECONDS).statusCode());
        }
    }

    @Test
    void aRecordingThatCannotBeReadIsRefused(@TempDir Path folder) throws IOException {
        assertThrows(UncheckedIOException.class, () -> RecordedSource.of(folder));
        Files.writeString(folder.resolve(RecordedSource.RECORDING),
                "[{\"method\": \"GET\", \"target\": \"/\", \"status\": 200, \"body\": \"../secret\"}]");
        assertThrows(IllegalArgumentException.class, () -> RecordedSource.of(folder));
        Files.writeString(folder.resolve(RecordedSource.RECORDING), "{}");
        assertThrows(IllegalArgumentException.class, () -> RecordedSource.of(folder));
    }
}
