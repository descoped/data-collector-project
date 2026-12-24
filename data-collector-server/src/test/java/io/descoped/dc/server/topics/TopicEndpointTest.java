package io.descoped.dc.server.topics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.server.specification.StoredSpecifications;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /topics}, on a topic a task of the server writes to Avro files, read while the task runs and after it: the
 * messages page by page with their contents, each content as a download, the refusals, and the content of an encrypted
 * store, which is given out only when the operator says so.
 */
class TopicEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOPIC = "browsed";
    private static final String HOST = "browse.test";

    @TempDir
    Path directory;

    private final ScriptedSource source = new ScriptedSource();
    @AutoClose
    private final SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source);
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private TestServer server;

    @AfterEach
    void stop() {
        source.releaseAll();
        client.close();
        if (server != null) {
            server.stop();
        }
    }

    private void start(Map<String, String> more) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "filesystem");
        configuration.put("filesystem.storage-folder", directory.resolve("store").toString());
        configuration.put("local-temp-folder", directory.resolve("temp").toString());
        // a window of the files is stored after a second, so a running task's messages are soon readable
        configuration.put("avro-file.max.seconds", "1");
        configuration.put("avro-file.max.bytes", "67108864");
        configuration.put("avro-file.sync.interval", "200");
        configuration.put("listing.min-interval-seconds", "0");
        configuration.put("data.collector.server.host", "127.0.0.1");
        configuration.put("data.collector.lmdb.directory", directory.resolve("lmdb").toString());
        configuration.put("data.collector.http.host-mapping",
                "https://" + HOST + "=" + host.url(ScriptedSource.NAME));
        configuration.putAll(more);
        server = TestServer.create(DynamicConfiguration.builder().values(configuration).build());
        server.start();
    }

    // two pages of three entries and two, each entry stored as <script> text, which no browser may run here
    private void script() {
        source.script(request -> Answer.json("2".equals(request.query("page"))
                ? "{\"items\":[{\"id\":\"d\"},{\"id\":\"e\"}]}"
                : "{\"items\":[{\"id\":\"a\"},{\"id\":\"b\"},{\"id\":\"c\"}],\"next\":2}"));
    }

    private static String specification() {
        return """
                specification BROWSED "a topic to browse" {
                  uses api 1, jq 1
                  topic "%s"
                  source "https://%s" {
                  }

                  feed list "/items?page=${page}" {
                    start page = 1
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                    next page = jq '.next'
                  }
                }
                """.formatted(TOPIC, HOST);
    }

    private HttpResponse<byte[]> send(String method, String path, String body) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(server.testURL(path)))
                .header("Authorization", server.authorization().orElseThrow())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private JsonNode get(String path) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = send("GET", path, null);
        assertEquals(200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
        return JSON.readTree(response.body());
    }

    // reads a path until it shows what is waited for: the storage makes a message readable a moment after it is written
    private JsonNode await(String path, Predicate<JsonNode> condition) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (true) {
            JsonNode answer = get(path);
            if (condition.test(answer)) {
                return answer;
            }
            assertTrue(System.nanoTime() < deadline, () -> path + " stayed at " + answer);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        }
    }

    private static List<String> positions(JsonNode answer) {
        List<String> positions = new ArrayList<>();
        answer.get("messages").forEach(message -> positions.add(message.get("position").asText()));
        return positions;
    }

    private static String messages(String query) {
        return "/topics/" + TOPIC + "/messages" + query;
    }

    private static String content(JsonNode message, String key) {
        return messages("/" + message.get("id").asText() + "/content/" + key);
    }

    private void awaitTheEndOfTheTask() throws IOException, InterruptedException {
        await("/tasks", JsonNode::isEmpty);
    }

    @Test
    @Timeout(180)
    void thatATopicIsBrowsedWhileItsTaskRunsAndAfterIt() throws Exception {
        script();
        ScriptedSource.Hold hold = source.hold("GET", "/items?page=2");
        start(Map.of());
        assertEquals(201, send("PUT", "/tasks", specification()).statusCode());
        assertTrue(hold.awaitArrived(60, TimeUnit.SECONDS), "the task asks for its second page");

        assertEquals("[{\"name\":\"" + TOPIC + "\"}]", get("/topics").get("topics").toString());
        JsonNode running = await(messages(""), answer -> answer.get("messages").size() == 3);
        assertEquals(List.of("a", "b", "c"), positions(running));
        assertTrue(running.get("end").asBoolean(), running::toString);

        hold.release();
        awaitTheEndOfTheTask();
        JsonNode all = await(messages(""), answer -> answer.get("messages").size() == 5);
        assertEquals(List.of("a", "b", "c", "d", "e"), positions(all), "the run is not disturbed: each once, in order");
        assertEquals(TOPIC, all.get("topic").asText());
        assertTrue(all.get("end").asBoolean());
        assertFalse(all.get("encrypted").asBoolean());
        assertEquals("e", all.get("last").get("position").asText());

        assertReadPageByPage();
        assertReadByTime(all);
        assertDownloadedAsStored(all.get("messages").get(1));

        JsonNode pages = await("/topics/" + TOPIC + "-pages/messages", answer -> answer.get("messages").size() > 0);
        assertTrue(pages.get("messages").get(0).get("contents").size() > 0, pages::toString);
    }

    private void assertReadPageByPage() throws Exception {
        JsonNode first = get(messages("?limit=2"));
        assertEquals(List.of("a", "b"), positions(first));
        assertFalse(first.get("end").asBoolean());
        assertEquals("e", first.get("last").get("position").asText());
        JsonNode second = get(messages("?limit=2&after=" + first.get("messages").get(1).get("id").asText()));
        assertEquals(List.of("c", "d"), positions(second));
        assertFalse(second.get("end").asBoolean());
        JsonNode third = get(messages("?limit=2&after=" + second.get("messages").get(1).get("id").asText()));
        assertEquals(List.of("e"), positions(third));
        assertTrue(third.get("end").asBoolean());
        JsonNode none = get(messages("?after=" + third.get("messages").get(0).get("id").asText()));
        assertEquals(List.of(), positions(none));
        assertTrue(none.get("end").asBoolean());
    }

    private void assertReadByTime(JsonNode all) throws Exception {
        String firstTime = all.get("messages").get(0).get("timestamp").asText();
        assertEquals(5, get(messages("?since=" + firstTime)).get("messages").size());
        assertEquals(0, get(messages("?since=" + Instant.parse(all.get("last").get("timestamp").asText())
                .plusSeconds(1))).get("messages").size());
    }

    private void assertDownloadedAsStored(JsonNode message) throws Exception {
        assertEquals(1, message.get("contents").size(), message::toString);
        JsonNode content = message.get("contents").get(0);
        assertEquals("entry", content.get("key").asText());
        assertTrue(content.get("type").asText().startsWith("application/json"), content::toString);
        byte[] stored = "{\"id\":\"b\"}".getBytes(StandardCharsets.UTF_8);
        assertEquals(stored.length, content.get("bytes").asInt());

        HttpResponse<byte[]> download = send("GET", content(message, "entry"), null);
        assertEquals(200, download.statusCode());
        assertArrayEquals(stored, download.body());
        assertEquals("application/octet-stream", download.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("nosniff", download.headers().firstValue("X-Content-Type-Options").orElseThrow());
        assertEquals("sandbox", download.headers().firstValue("Content-Security-Policy").orElseThrow());
        assertEquals("attachment", download.headers().firstValue("Content-Disposition").orElseThrow());
        assertEquals("{\"id", new String(send("GET", content(message, "entry") + "?bytes=4", null).body(),
                StandardCharsets.UTF_8));

        assertEquals(404, send("GET", content(message, "nothing"), null).statusCode());
        assertEquals(404, send("GET", messages("/" + TimeOrderedIds.generate() + "/content/entry"), null)
                .statusCode(), "an id after the last message, without waiting");
        assertEquals(404, send("GET", "/topics/never-written/messages/" + message.get("id").asText()
                + "/content/entry", null).statusCode());
    }

    @Test
    @Timeout(60)
    void thatANameOrAParameterThatIsNoneIsRefused() throws Exception {
        start(Map.of());
        for (String path : List.of("/topics/../messages", "/topics/%2E%2E/messages", "/topics/..%2Fstore/messages",
                "/topics/a%2Fb/messages", "/topics/" + "x".repeat(101) + "/messages", "/topics//messages",
                messages("?limit=0"), messages("?limit=201"), messages("?limit=1&limit=2"), messages("?after=1"),
                messages("?after=" + UUID.randomUUID()), messages("?since=yesterday"),
                messages("/" + UUID.randomUUID() + "/content/entry"),
                messages("/" + TimeOrderedIds.generate() + "/content/entry?bytes=-1"),
                "/topics/a", "/topics/a/other")) {
            assertEquals(400, send("GET", path, null).statusCode(), path);
        }
        assertEquals(400, send("POST", "/topics", "").statusCode());

        JsonNode none = get("/topics/never-written/messages");
        assertEquals("[]", none.get("messages").toString());
        assertTrue(none.get("end").asBoolean());
        assertTrue(none.get("last").isNull());
    }

    @Test
    @Timeout(60)
    void thatTheTopicsOfStoredSpecificationsAndOfIntegrityChecksAreListed() throws Exception {
        script();
        Path specifications = directory.resolve("specifications");
        Files.createDirectories(specifications);
        Files.writeString(specifications.resolve("browsed.dc"), specification());
        Files.writeString(specifications.resolve("unread.dc"), "a draft in progress");
        Files.writeString(specifications.resolve("never-ran.dc"), specification().replace(TOPIC, "never-ran"));
        Files.createDirectories(directory.resolve("lmdb").resolve("checked"));
        start(Map.of(StoredSpecifications.DIRECTORY, specifications.toString()));
        assertEquals("[{\"name\":\"checked\"}]", get("/topics").get("topics").toString());

        assertEquals(201, send("PUT", "/tasks", specification()).statusCode());
        awaitTheEndOfTheTask();
        await(messages(""), answer -> answer.get("messages").size() == 5);
        server.stop();
        // a server started anew has started no task: the topic is known by the stored specification
        start(Map.of(StoredSpecifications.DIRECTORY, specifications.toString()));
        assertEquals("[{\"name\":\"browsed\"},{\"name\":\"checked\"}]", get("/topics").get("topics").toString());
    }

    @Test
    @Timeout(180)
    void thatTheContentOfAnEncryptedStoreIsGivenOutOnlyWhenTheOperatorSaysSo() throws Exception {
        script();
        Path secrets = Files.createDirectories(directory.resolve("secrets"));
        Files.write(secrets.resolve("content-key"), "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        Map<String, String> encrypted = new LinkedHashMap<>();
        encrypted.put("data.collector.content.rawdata.encryption.secrets.provider", "mounted");
        encrypted.put("data.collector.content.rawdata.encryption.secrets.mounted.directory", secrets.toString());
        encrypted.put("data.collector.content.rawdata.encryption.keys", "content-key");
        start(encrypted);
        assertEquals(201, send("PUT", "/tasks", specification()).statusCode());
        awaitTheEndOfTheTask();

        JsonNode listed = await(messages(""), answer -> answer.get("messages").size() == 5);
        assertTrue(listed.get("encrypted").asBoolean());
        JsonNode message = listed.get("messages").get(0);
        assertEquals("entry", message.get("contents").get(0).get("key").asText(), "the listing is served");
        HttpResponse<byte[]> refused = send("GET", content(message, "entry"), null);
        assertEquals(403, refused.statusCode());
        assertTrue(new String(refused.body(), StandardCharsets.UTF_8).contains(TopicController.BROWSE_ENCRYPTED));
        // an answer of the source is what a task would store: a probe is refused as well, before anything is sent
        int sent = source.requests().size();
        String probe = JSON.writeValueAsString(Map.of("specification", specification()));
        HttpResponse<byte[]> notProbed = send("POST", "/specifications/probe?function=list", probe);
        assertEquals(403, notProbed.statusCode());
        assertTrue(new String(notProbed.body(), StandardCharsets.UTF_8).contains(TopicController.BROWSE_ENCRYPTED));
        assertEquals(sent, source.requests().size());

        server.stop();
        encrypted.put(TopicController.BROWSE_ENCRYPTED, "true");
        start(encrypted);
        HttpResponse<byte[]> given = send("GET", content(message, "entry"), null);
        assertEquals(200, given.statusCode());
        assertEquals("{\"id\":\"a\"}", new String(given.body(), StandardCharsets.UTF_8));
        HttpResponse<byte[]> probed = send("POST", "/specifications/probe?function=list", probe);
        assertEquals(200, probed.statusCode(), () -> new String(probed.body(), StandardCharsets.UTF_8));
        assertEquals(200, JSON.readTree(probed.body()).get("response").get("status").asInt());
        assertEquals(sent + 1, source.requests().size());
    }
}
