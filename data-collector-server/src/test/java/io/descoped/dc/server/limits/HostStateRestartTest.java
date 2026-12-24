package io.descoped.dc.server.limits;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The host state store across a restart of the server, from the text of a specification and the scripted source:
 * a task meets a block; the server is stopped and started again on the same LMDB directory; the operator sees the
 * block kept; a new task on the host fails at once, saying so and when the block ends, and sends nothing; after
 * DELETE /limits/<host> the next task probes the host and completes. A ceiling a block left survives the restart and
 * rises again after the forget time (a short one in the test's configuration). The store's directory, beside the
 * topics' indexes, is no topic: neither GET /recovery nor GET /check-integrity lists it. The source is durable.test, a
 * host no other test sends to, mapped to a scripted source on a host of the test's own.
 */
class HostStateRestartTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HOST = "durable.test";

    // the scripted source, on a host of the test's own, closed after it
    private final ScriptedSource source = new ScriptedSource();
    @AutoClose
    private final SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source);
    private Path location;
    private TestServer server;
    private TestClient client;

    @BeforeEach
    void before() {
        source.reset();
        location = Path.of("target", "host-state-restart-test", Long.toString(System.nanoTime())).toAbsolutePath();
        LmdbEnvironment.removePath(location);
    }

    @AfterEach
    void after() {
        if (server != null) {
            server.stop();
        }
        source.reset();
    }

    // a server on a port chosen first, on the test's LMDB directory
    private void start(Map<String, String> more) {
        int port = freePort();
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.server.host", "127.0.0.1")
                // four places on any machine, so the host starts at the 4 at once the text declares
                .value("data.collector.worker.threads", "4")
                .value("data.collector.lmdb.directory", location.toString())
                .value("data.collector.http.host-mapping", "https://" + HOST + "=" + host.url(ScriptedSource.NAME))
                .values(more)
                .build();
        server = new TestServer(configuration, port);
        server.start();
        client = TestClient.create(server);
    }

    private void restart(Map<String, String> more) {
        server.stop();
        server = null;
        start(more);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String task(String id) {
        return """
                specification %s "a source that may block dc" {
                  uses api 1, jq 1
                  topic "%s"
                  source "https://%s" {
                    limits {
                      at most 4 at once
                      blocked when status 403
                    }
                  }

                  get list "/items" {
                  }
                }
                """.formatted(id, id, HOST);
    }

    // the store's directory has a name no topic can have: the recovery and the integrity check list the topics alone
    @Test
    @Timeout(60)
    void thatTheStoreIsNoTopicOfTheRecoveryOrTheIntegrityCheck() throws IOException {
        Files.createDirectories(location.resolve("a-topic"));
        start(Map.of());
        assertTrue(Files.isDirectory(location.resolve("_host-limits")), "the store is open beside the indexes");

        ResponseHelper<String> recovery = client.get("/recovery");
        assertEquals(200, recovery.response().statusCode());
        List<String> listed = new ArrayList<>();
        json(recovery.body()).forEach(topic -> listed.add(topic.asText()));
        assertEquals(List.of("a-topic"), listed, recovery.body());

        ResponseHelper<String> integrity = client.get("/check-integrity");
        assertEquals(200, integrity.response().statusCode());
        List<String> jobs = new ArrayList<>();
        json(integrity.body()).forEach(job -> jobs.add(job.path("topic").asText()));
        assertEquals(List.of("a-topic"), jobs, integrity.body());
    }

    private Optional<JsonNode> host() {
        ResponseHelper<String> answer = client.get("/limits/" + HOST);
        return answer.response().statusCode() == 200 ? Optional.of(json(answer.body())) : Optional.empty();
    }

    private JsonNode await(Predicate<JsonNode> condition, String what) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            Optional<JsonNode> shown = host();
            if (shown.isPresent() && condition.test(shown.get())) {
                return shown.get();
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        }
        throw new AssertionError(what + ": " + host().map(JsonNode::toString).orElse("nothing for the host"));
    }

    // the task of a specification in the worker history of /health, once it ended
    private JsonNode ended(String id) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            JsonNode history = json(client.get("/health").expect200Ok().body()).path("worker-history");
            for (JsonNode worker : history) {
                if (id.equals(worker.path("specificationId").asText()) && worker.hasNonNull("ended")) {
                    return worker;
                }
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        }
        throw new AssertionError("the task " + id + " did not end");
    }

    private List<String> listed() {
        List<String> hosts = new ArrayList<>();
        json(client.get("/limits").expect200Ok().body()).get("hosts").forEach(each -> hosts.add(each.get("host")
                .textValue()));
        return hosts;
    }

    @Test
    @Timeout(120)
    void thatABlockOutlivesARestartUntilTheOperatorClearsIt() {
        source.script(request -> Answer.text(403, "blocked"));
        start(Map.of());
        client.put("/tasks", task("durable-first")).expect201Created();
        JsonNode blocked = await(state -> !state.get("block").isNull(), "the first task meets a block");
        assertEquals(1, source.requests().size());
        assertEquals(2, blocked.get("ceiling").intValue(), "half the 4 at once at the block");

        restart(Map.of());
        JsonNode kept = host().orElseThrow();
        assertTrue(kept.get("stored").booleanValue(), kept::toString);
        assertEquals("BLOCKED", kept.get("block").get("why").textValue());
        assertTrue(kept.get("block").get("endsInMillis").longValue() > 0);
        assertEquals(2, kept.get("ceiling").intValue());
        assertTrue(listed().contains(HOST), "GET /limits lists the host kept");
        JsonNode store = json(client.get("/health").expect200Ok().body()).get("host-state-store");
        assertEquals("local", store.get("store").textValue(), store::toString);
        assertTrue(store.get("hosts").intValue() >= 1, store::toString);

        client.put("/tasks", task("durable-second")).expect201Created();
        JsonNode second = ended("durable-second");
        String cause = second.path("failure-cause").asText();
        assertTrue(cause.contains("The host " + HOST + " blocked dc (status 403, which the specification declares a"
                + " block): its requests are not sent while the block is active, until "), cause);
        assertEquals(1, source.requests().size(), "the second task sends nothing");

        JsonNode cleared = json(client.delete("/limits/" + HOST).expect200Ok().body());
        assertTrue(cleared.get("block").isNull(), cleared::toString);
        assertEquals(409, client.delete("/limits/" + HOST).response().statusCode());
        source.script(request -> Answer.json("{}"));
        client.put("/tasks", task("durable-third")).expect201Created();
        JsonNode third = ended("durable-third");
        assertFalse(third.hasNonNull("failure-cause"), third::toString);
        assertEquals(2, source.requests().size(), "the third task probes the host");

        restart(Map.of());
        JsonNode after = host().orElseThrow();
        assertTrue(after.get("block").isNull(), "the clear is kept too: " + after);
        assertFalse(after.toString().contains("/items"), "no URL");
    }

    @Test
    @Timeout(120)
    void thatALearnedCeilingSurvivesARestartAndRisesAgainAfterTheForgetTime() {
        Map<String, String> shortForget = Map.of("data.collector.limits.forget", "PT8S");
        source.script(request -> Answer.text(403, "blocked"));
        start(shortForget);
        client.put("/tasks", task("forget-first")).expect201Created();
        await(state -> !state.get("block").isNull(), "the task meets a block");
        long blockedAt = System.nanoTime();
        client.delete("/limits/" + HOST).expect200Ok();

        restart(shortForget);
        JsonNode kept = host().orElseThrow();
        assertTrue(System.nanoTime() - blockedAt < TimeUnit.SECONDS.toNanos(8), "read before the forget time");
        assertEquals(2, kept.get("ceiling").intValue(), "the ceiling survives the restart: " + kept);
        assertTrue(kept.get("stored").booleanValue());

        JsonNode risen = await(state -> state.get("ceiling").isNull(), "the ceiling rises again");
        assertTrue(System.nanoTime() - blockedAt >= TimeUnit.SECONDS.toNanos(7), "not before the forget time");
        assertNotNull(risen.get("limit"));
    }
}
