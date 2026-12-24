package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The stored specifications ({@code /specifications} and {@code /specifications/<name>}): files of the folder the
 * configuration names, listed, read, written with {@code If-Match} or {@code If-None-Match} and deleted, and no name that is not one reaching a
 * path; {@code POST /specifications/format}; all behind the server's authentication.
 */
class StoredSpecificationEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEXT = "specification A \"ø\" {\r\n}\n";

    @TempDir
    Path directory;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private TestServer server;

    @AfterEach
    void stop() {
        client.close();
        if (server != null) {
            server.stop();
        }
    }

    private Path folder() {
        return directory.resolve("specifications");
    }

    private void start(Map<String, String> more) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.server.host", "127.0.0.1");
        configuration.put("data.collector.lmdb.directory", directory.resolve("lmdb").toString());
        configuration.putAll(more);
        server = TestServer.create(DynamicConfiguration.builder().values(configuration).build());
        server.start();
    }

    private void startWithFolder() {
        start(Map.of(StoredSpecifications.DIRECTORY, folder().toString()));
    }

    private HttpResponse<String> send(String method, String path, String body, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.testURL(path)))
                .header("Authorization", server.authorization().orElseThrow())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode json(HttpResponse<String> response) throws IOException {
        return JSON.readTree(response.body());
    }

    private static String etag(String text) throws NoSuchAlgorithmException {
        return "\"" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8))) + "\"";
    }

    private List<String> files() throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile).map(path -> directory.relativize(path).toString())
                    .filter(path -> !path.startsWith("lmdb")).sorted().toList();
        }
    }

    @Test
    @Timeout(60)
    void thatATextIsStoredReadListedReplacedAndDeleted() throws Exception {
        startWithFolder();
        assertEquals("[]", json(send("GET", "/specifications", null)).get("specifications").toString(),
                "a folder that is not there holds none");

        HttpResponse<String> written = send("PUT", "/specifications/b.draft_1", TEXT);
        assertEquals(200, written.statusCode(), written.body());
        assertEquals("b.draft_1", json(written).get("name").asText());
        assertEquals(TEXT.getBytes(StandardCharsets.UTF_8).length, json(written).get("bytes").asInt());
        assertEquals(etag(TEXT), json(written).get("etag").asText());
        assertEquals(etag(TEXT), written.headers().firstValue("ETag").orElseThrow());
        assertArrayEquals(TEXT.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(folder().resolve("b.draft_1.dc")),
                "the bytes as they were sent");

        HttpResponse<String> read = send("GET", "/specifications/b.draft_1", null);
        assertEquals(200, read.statusCode());
        assertEquals(TEXT, read.body());
        assertEquals("text/plain; charset=utf-8", read.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(etag(TEXT), read.headers().firstValue("ETag").orElseThrow());
        assertTrue(read.headers().firstValue("Last-Modified").orElseThrow().endsWith(" GMT"));

        send("PUT", "/specifications/a", "");
        List<String> names = new ArrayList<>();
        json(send("GET", "/specifications", null)).get("specifications")
                .forEach(entry -> names.add(entry.get("name").asText() + " " + entry.get("bytes").asInt()));
        assertEquals(List.of("a 0", "b.draft_1 " + TEXT.getBytes(StandardCharsets.UTF_8).length), names);

        assertEquals(204, send("DELETE", "/specifications/a", null).statusCode());
        assertEquals(404, send("DELETE", "/specifications/a", null).statusCode());
        assertEquals(404, send("GET", "/specifications/a", null).statusCode());
        assertEquals(List.of("specifications/b.draft_1.dc"), files(), "no temporary file is left");
    }

    @Test
    @Timeout(60)
    void thatIfMatchGuardsTheStoredText() throws Exception {
        startWithFolder();
        HttpResponse<String> absent = send("PUT", "/specifications/a", "one", "If-Match", "*");
        assertEquals(412, absent.statusCode(), absent.body());
        assertTrue(files().isEmpty());

        send("PUT", "/specifications/a", "one");
        assertEquals(200, send("PUT", "/specifications/a", "two", "If-Match", etag("one")).statusCode());
        HttpResponse<String> stale = send("PUT", "/specifications/a", "three", "If-Match", etag("one"));
        assertEquals(412, stale.statusCode(), stale.body());
        assertFalse(json(stale).get("message").asText().isEmpty());
        assertEquals("two", send("GET", "/specifications/a", null).body());
        assertEquals(200, send("PUT", "/specifications/a", "three", "If-Match", "*").statusCode());
    }

    // a text saved under a new name replaces none, whatever was stored since the client listed the names
    @Test
    @Timeout(60)
    void thatIfNoneMatchStoresOnlyUnderANewName() throws Exception {
        startWithFolder();
        assertEquals(200, send("PUT", "/specifications/a", "one", "If-None-Match", "*").statusCode());
        HttpResponse<String> taken = send("PUT", "/specifications/a", "two", "If-None-Match", "*");
        assertEquals(412, taken.statusCode(), taken.body());
        assertFalse(json(taken).get("message").asText().isEmpty());
        assertEquals(412, send("PUT", "/specifications/a", "two", "If-None-Match", etag("one")).statusCode());
        assertEquals("one", send("GET", "/specifications/a", null).body());
        assertEquals(200, send("PUT", "/specifications/a", "two", "If-None-Match", etag("other")).statusCode());
    }

    @Test
    @Timeout(60)
    void thatANameThatIsNoneReachesNoPath() throws Exception {
        startWithFolder();
        Files.writeString(directory.resolve("outside.dc"), "not a stored specification");
        for (String name : List.of("..", ".", "%2E%2E", "..%2Foutside", "%2E%2E%2Foutside", "..%5Coutside",
                "a%2Fb", ".hidden", "a.", "a%00b", "a%20b", "validate", "dry-run", "format", "probe",
                "x".repeat(101))) {
            for (String method : List.of("PUT", "GET", "DELETE")) {
                HttpResponse<String> response = send(method, "/specifications/" + name,
                        "PUT".equals(method) ? "text" : null);
                assertTrue(response.statusCode() == 400, method + " " + name + " " + response.statusCode());
                assertFalse(response.body().contains("not a stored specification"));
            }
        }
        assertEquals(400, send("PUT", "/specifications/a/b", "text").statusCode(), "a path below a name");
        assertEquals(400, send("PUT", "/specifications/", "text").statusCode());
        assertEquals(400, send("PUT", "/specifications/draft", "text").statusCode(), "draft takes GET and POST");
        assertEquals(List.of("outside.dc"), files());
    }

    @Test
    @Timeout(60)
    void thatWithoutAFolderEveryStorageEndpointNamesTheKey() throws Exception {
        start(Map.of());
        for (String[] request : new String[][]{{"GET", "/specifications"}, {"GET", "/specifications/a"},
                {"PUT", "/specifications/a"}, {"DELETE", "/specifications/a"}}) {
            HttpResponse<String> response = send(request[0], request[1], "PUT".equals(request[0]) ? "text" : null);
            assertEquals(404, response.statusCode(), request[0] + " " + request[1]);
            assertTrue(json(response).get("message").asText().contains(StoredSpecifications.DIRECTORY));
        }
    }

    // also above the 2 MiB Undertow takes of a body unless a handler asks for more
    @Test
    @Timeout(60)
    void thatABodyUpToTheLargestIsStoredAndALargerOneIsNot() throws Exception {
        start(Map.of(StoredSpecifications.DIRECTORY, folder().toString(), SpecificationBody.MAX_BODY_BYTES,
                String.valueOf(3 * 1024 * 1024)));
        HttpResponse<String> large = send("PUT", "/specifications/large", "x".repeat(3 * 1024 * 1024));
        assertEquals(200, large.statusCode(), large.body());

        HttpResponse<String> larger = send("PUT", "/specifications/larger", "x".repeat(3 * 1024 * 1024 + 1));
        assertEquals(413, larger.statusCode());
        assertEquals(List.of("specifications/large.dc"), files());
    }

    @Test
    @Timeout(60)
    void thatEveryEndpointRequiresTheToken() throws Exception {
        startWithFolder();
        for (String path : List.of("/specifications", "/specifications/a", "/specifications/draft", "/topics",
                "/topics/a/messages")) {
            HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(server.testURL(path)))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, response.statusCode(), path);
        }
    }

    @Test
    @Timeout(60)
    void thatATextIsFormattedOrItsMistakesAreGiven() throws Exception {
        start(Map.of());
        HttpResponse<String> formatted = send("POST", "/specifications/format", """
                specification f "f" {
                uses api 1
                    topic "f"
                  get list "http://localhost/list" {
                  }
                }
                """);
        assertEquals(200, formatted.statusCode(), formatted.body());
        assertEquals("""
                specification f "f" {
                  uses api 1
                  topic "f"

                  get list "http://localhost/list" {
                  }
                }
                """, json(formatted).get("text").asText());
        assertEquals("[]", json(formatted).get("diagnostics").toString());

        JsonNode wrong = json(send("POST", "/specifications/format", "specification { s3cr3t"));
        assertTrue(wrong.get("text").isNull(), wrong::toString);
        assertTrue(wrong.get("diagnostics").get(0).get("code").asText().startsWith("syntax."), wrong::toString);
        assertTrue(wrong.get("diagnostics").get(0).get("line").isInt(), wrong::toString);

        JsonNode empty = json(send("POST", "/specifications/format", " \n"));
        assertTrue(empty.get("text").isNull(), empty::toString);
        assertEquals("specification.empty", empty.get("diagnostics").get(0).get("code").asText());
    }
}
