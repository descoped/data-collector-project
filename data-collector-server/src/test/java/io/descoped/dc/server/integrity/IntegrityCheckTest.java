package io.descoped.dc.server.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test requires vm arg: --add-opens java.base/java.nio=lmdbjava --add-exports=java.base/sun.nio.ch=lmdbjava
 */
public class IntegrityCheckTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static final int NUMBER_OF_MESSAGES = 25000;
    private static final Logger LOG = LoggerFactory.getLogger(IntegrityCheckTest.class);

    static void produceMessages(ContentStream contentStream, String prefixTopic) {
        try (ContentStreamProducer producer = contentStream.producer(prefixTopic + "test-stream")) {
            for (int n = 0; n < NUMBER_OF_MESSAGES; n++) {
                producer.publishBuilders(producer.builder().position(String.valueOf(n)).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));

                if (n == 10 || n == 25 || n == 50) {
                    producer.publishBuilders(producer.builder().position(String.valueOf(n)).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }

                if (n == 25 || n == 50) {
                    producer.publishBuilders(producer.builder().position(String.valueOf(n)).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }

                if (n == 50) {
                    producer.publishBuilders(producer.builder().position(String.valueOf(n)).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void testIntegrityChecker() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .build();

        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        ContentStore contentStore = contentStoreComponent.getDelegate();

        Thread producerThread = new Thread(() -> produceMessages(contentStore.contentStream(), ""));
        producerThread.start();
        producerThread.join();

        Path dbPath = CommonUtils.currentPath().resolve("target").resolve("lmdb");
        LmdbEnvironment.removePath(dbPath);
        Map<String, IntegrityCheckJob> jobs = new LinkedHashMap<>();
        CompletableFuture<IntegrityCheckJob> future = CompletableFuture.supplyAsync(() -> {
            try (LmdbEnvironment lmdbEnvironment = new LmdbEnvironment(configuration, dbPath, "test-stream")) {
                try (IntegrityCheckIndex index = new IntegrityCheckIndex(lmdbEnvironment)) {
                    IntegrityCheckJob job = new IntegrityCheckJob(configuration, contentStoreComponent, index, new IntegrityCheckJobSummary());
                    jobs.put("test-stream", job);
                    LOG.trace("Running jobs: {}", jobs);
                    job.consume("test-stream");
                    return job;
                }
            }
        }).exceptionally(throwable -> {
            LOG.error("Ended exceptionally with error: {}", CommonUtils.captureStackTrace(throwable));
            if (throwable instanceof RuntimeException runtimeException) {
                throw runtimeException;
            } else if (throwable instanceof Error error) {
                throw error;
            } else {
                throw new RuntimeException(throwable);
            }
        });
        IntegrityCheckJob job = future.join();

        IntegrityCheckJobSummary.Summary summary = job.getSummary();
        LOG.trace("LastPos: {} -- CurrPos: {}", summary.lastPosition, summary.currentPosition);

        contentStoreComponent.close();

        String json = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(summary);
        LOG.trace("summary: {}", json);

        // every message is checked; positions 10, 25 and 50 are produced more than once
        assertEquals(NUMBER_OF_MESSAGES + 6, summary.checkedPositions);
        assertEquals(3, summary.affectedPositions);
    }

    @Test
    void testIntegrityCheckerController() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.directory", "./target")
                .build();

        TestServer server = TestServer.create(configuration);
        TestClient client = TestClient.create(server);
        server.start();

        ContentStoreComponent contentStoreComponent = server.getApplication().unwrap(ContentStoreComponent.class);
        ContentStore contentStore = contentStoreComponent.getDelegate();

        Thread producerThread = new Thread(() -> produceMessages(contentStore.contentStream(), "2020-"));
        producerThread.start();
        producerThread.join();

        {
            ResponseHelper<String> response = client.put("/check-integrity/2020-test-stream");
            response.expect201Created();
        }

        {
            ResponseHelper<String> response = client.get("/check-integrity");
            LOG.trace("job-list: {}", response.expect200Ok().body());
        }

        {
            while (true) {
                ResponseHelper<String> response = client.get("/check-integrity/2020-test-stream");
                if (!response.body().isEmpty()) {
                    JsonNode statusNode = JSON.readValue(response.body(), JsonNode.class).get("status");
                    if ("CLOSED".equals(statusNode.asText())) {
                        break;
                    }
                }
                Thread.sleep(250);
            }
        }

        LOG.trace("Completed integrity check !!");

        {
            ResponseHelper<String> response = client.get("/check-integrity/2020-test-stream/full");
            LOG.trace("job-full-summary:\n{}", response.expect200Ok().body());
        }

        {
            client.put("/check-integrity/2020-test-stream").expect201Created();
            // 200 cancels the running job; 400 when the job over the small test topic has already finished (#41)
            ResponseHelper<String> response = client.delete("/check-integrity/2020-test-stream");
            LOG.trace("cancel-job: {}", response.expectAnyOf(200, 400).response().statusCode());
        }

        Thread.sleep(250);

        server.stop();
    }

    // a topic whose name ends in full has a summary as any other; while its check runs it is listed once, has not
    // ended, and its full summary is not written yet. The topic is empty, so the check waits for a first message
    @Test
    @Timeout(60)
    void thatARunningCheckIsListedOnceAndHasNotEnded(@TempDir Path directory) throws Exception {
        TestServer server = TestServer.create(DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT30S")
                .value("data.collector.lmdb.max-bytes", "10485760")
                .value("data.collector.lmdb.directory", directory.toString())
                .build());
        TestClient client = TestClient.create(server);
        server.start();
        try {
            client.put("/check-integrity/carefull").expect201Created();
            JsonNode running = awaitStatus(client, true);
            assertFalse(running.hasNonNull("ended"), running::toString);
            JsonNode listed = JSON.readTree(client.get("/check-integrity").expect200Ok().body());
            assertEquals(1, listed.size(), listed::toString);
            assertEquals("carefull", listed.get(0).get("topic").asText());
            assertEquals("RUNNING", listed.get(0).get("status").asText());
            assertEquals(409, client.get("/check-integrity/carefull/full").response().statusCode());

            client.delete("/check-integrity/carefull").expect200Ok();
            JsonNode ended = awaitStatus(client, false);
            assertTrue(ended.hasNonNull("ended"), ended::toString);
            JsonNode full = JSON.readTree(client.get("/check-integrity/carefull/full").expect200Ok().body());
            assertTrue(full.has("duplicates"), full::toString);
        } finally {
            server.stop();
        }
    }

    // the summary once the check runs, or once it does not
    private static JsonNode awaitStatus(TestClient client, boolean running) throws Exception {
        while (true) {
            JsonNode summary = JSON.readTree(client.get("/check-integrity/carefull").expect200Ok().body());
            if ("RUNNING".equals(summary.get("status").asText()) == running) {
                return summary;
            }
            Thread.sleep(50);
        }
    }

    @Test
    void writeJsonChunk() throws IOException {
        Path jsonExportPath = CommonUtils.currentPath().resolve("target").resolve("lmdb").resolve("export");
        LmdbEnvironment.removePath(jsonExportPath);
        try (JsonArrayWriter writer = new JsonArrayWriter(jsonExportPath, "summary.json", 50)) {
            {
                ObjectNode rootNode = writer.mapper().createObjectNode();
                ObjectNode childNode = writer.mapper().createObjectNode();
                childNode.put("key", "value");
                rootNode.set("field", childNode);
                writer.write(rootNode);
            }
            {
                ObjectNode rootNode = writer.mapper().createObjectNode();
                rootNode.put("field2", "value");
                writer.write(rootNode);
            }
        }

        JsonNode written = JSON.readValue(Files.readString(jsonExportPath.resolve("summary.json")), JsonNode.class);
        assertEquals(2, written.size());
        assertEquals("value", written.get(1).get("field2").asText());
    }

    // #60: the topic's last position also occurs earlier; the check runs to the last message, not to that occurrence
    @Test
    void thatTheCheckRunsToTheLastMessage() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        IntegrityCheckJob job;
        try {
            ContentStore contentStore = contentStoreComponent.getDelegate();
            try (ContentStreamProducer producer = contentStore.contentStream().producer("repeat-stream")) {
                for (String position : new String[]{"a", "b", "c", "d", "b"}) {
                    producer.publishBuilders(producer.builder().position(position).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }

            Path dbPath = CommonUtils.currentPath().resolve("target").resolve("lmdb-repeat");
            LmdbEnvironment.removePath(dbPath);
            try (LmdbEnvironment lmdbEnvironment = new LmdbEnvironment(configuration, dbPath, "repeat-stream");
                 IntegrityCheckIndex index = new IntegrityCheckIndex(lmdbEnvironment)) {
                job = new IntegrityCheckJob(configuration, contentStoreComponent, index, new IntegrityCheckJobSummary());
                job.consume("repeat-stream");
            }
        } finally {
            contentStoreComponent.close();
        }

        assertEquals(5, job.getSummary().checkedPositions);
        assertEquals("b", job.getSummary().lastPosition);
    }
}
