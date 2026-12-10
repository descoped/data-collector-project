package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the health a run reports (L3, L5, L6, L7, L18 of the engine inventory): the worker's health JSON, as the
 * server lists it in /health, with every property name and the values that do not depend on time or on the machine.
 * Each test is the text of a specification (EngineCase) against a source it scripts; the run has its health as the
 * server gives a worker its health (EngineCase.Settings#health): "start-function" is the kind of the text's first
 * function (feed, as the model's Feed), and "start-function-id" its name.
 *
 * Run with -Dgolden.update=true to rewrite the golden file after a deliberate change, and read its diff.
 */
@ExtendWith(TestServerExtension.class)
class WorkerHealthPinTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static final Path GOLDEN = Path.of("src/test/resources/golden/health/worker.txt");
    static final String MASK = "*";
    static final String TOPIC = "sample-items";
    static final String FIRST = "1001";
    static final String SECOND = "1002";
    static final String LAST_POSITION = "/content-stream/last-position";
    static final String START_POSITION = "/content-stream/start-position";
    static final String EXPECTED = "/request-info/expected-count";
    static final String COMPLETED = "/request-info/completed-count";
    // values of time, of the machine (the pool follows the processor count) and of how the releases were batched
    static final Set<String> VOLATILE = Set.of(
            "worker-id", "started", "ended", "duration",
            "request-info.avg-requests-per-second",
            "content-stream.last-seen",
            "content-stream.last-published-buffer-count",
            "thread-pool.core-pool-size", "thread-pool.maximum-pool-size");

    // three pages of 2, 1 and 0 entries, the page number in each; a run resumes at the page after the last kept page
    static final String SPECIFICATION = """
            specification SAMPLE-ITEMS "items" {
              uses api 1, jq 1
              topic "sample-items"
              source "https://source.test" {
                header accept = "application/json"
              }

              feed loop "https://source.test/api/items?page=${fromPage}&size=2" {
                start fromPage = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next fromPage = jq '.page.number' + 1
              }
            }
            """;
    static final List<String> PAGES = List.of("""
            {"items": [{"id": "1001", "name": "first"}, {"id": "1002", "name": "second"}], "page": {"number": 0}}""", """
            {"items": [{"id": "1003", "name": "third"}], "page": {"number": 1}}""", """
            {"items": [], "page": {"number": 2}}""");

    @Inject
    TestServer testServer;

    // each page as the recording of 2.x's golden run had it, with a line end, so the page documents are as large
    static Answer pages(Received request) {
        return Answer.json(PAGES.get(Integer.parseInt(request.query("page"))) + "\n");
    }

    static ObjectNode rendered(HealthWorkerResource resource) {
        return JSON.convertValue(resource.resource(), ObjectNode.class);
    }

    // every leaf of the document as "path = value"; an array's elements share the path of the array
    static void leaves(String path, JsonNode node, TreeMap<String, String> leaves) {
        if (node.isObject()) {
            node.properties().forEach(property ->
                    leaves(path.isEmpty() ? property.getKey() : path + "." + property.getKey(), property.getValue(), leaves));
        } else if (node.isArray()) {
            node.forEach(element -> leaves(path + "[]", element, leaves));
        } else {
            leaves.put(path, VOLATILE.contains(path) || path.endsWith("-duration-millis") ? MASK : node.asText());
        }
    }

    // the leaves of the rendered resource, one "path = value" a line, in the order of the paths
    static String pinned(HealthWorkerResource resource) {
        TreeMap<String, String> leaves = new TreeMap<>();
        leaves("", rendered(resource), leaves);
        StringBuilder text = new StringBuilder();
        leaves.forEach((path, value) -> text.append(path).append(" = ").append(value).append('\n'));
        return text.toString();
    }

    // a case whose runs have their health, against the three pages, read ahead 5
    EngineCase sampleItems() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(WorkerHealthPinTest::pages);
        engineCase.settings().health().readAhead(5);
        return engineCase;
    }

    // L3, L6, L7: the health of a run of three pages. Five requests' worth of read-ahead (prefetch-threshold 5), every
    // page's items done (prefetch-count 0), three positions expected and completed, the first and last released
    @Test
    @Timeout(60)
    void thatARunReportsThisHealthJson() throws Exception {
        try (EngineCase engineCase = sampleItems()) {
            Run run = engineCase.start(SPECIFICATION);
            Ending ending = run.awaitEnd();
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);

            assertNotNull(engineCase.health(run), "the run has its health");
            StreamSnapshot.assertGolden(pinned(engineCase.health(run)), GOLDEN);
            assertEquals(List.of("GET /api/items?page=0&size=2", "GET /api/items?page=1&size=2", "GET /api/items?page=2&size=2"),
                    engineCase.source().lines());
        }
    }

    // L7, L18: a second run with nothing new reads the page mark of the last kept page (1), and asks for its next,
    // page 2, which is empty. It releases no position: neither its start position nor its last position is set (the
    // page mark is not a position of the stream). No position is expected or completed
    @Test
    @Timeout(60)
    void thatAResumedRunWithNothingNewHasNoPosition() throws Exception {
        try (EngineCase engineCase = sampleItems()) {
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(SPECIFICATION).status());
            Run resumed = engineCase.start(SPECIFICATION);
            assertEquals(WorkerStatus.COMPLETED, resumed.awaitEnd().status());

            ObjectNode health = rendered(engineCase.health(resumed));
            assertTrue(health.at(LAST_POSITION).isNull(), health.toString());
            assertTrue(health.at(START_POSITION).isNull(), health.toString());
            assertEquals(0, health.at(EXPECTED).asInt(), health.toString());
            assertEquals(0, health.at(COMPLETED).asInt(), health.toString());
            assertEquals(1, health.at("/request-info/request-count").asInt(), health.toString());
            assertEquals(List.of(FIRST, SECOND, "1003"), engineCase.positions(TOPIC), "nothing is written again");
            assertEquals("GET /api/items?page=2&size=2", engineCase.source().lines().getLast());
        }
    }

    // L5: outside a feed no position is expected or completed, though the items are published; the positions are
    // released all the same, and there is no read-ahead
    @Test
    @Timeout(60)
    void thatARunWithoutAFeedCountsNoExpectedOrCompletedPosition() throws Exception {
        try (EngineCase engineCase = sampleItems()) {
            Run run = engineCase.start("""
                    specification SAMPLE-ITEMS "one page" {
                      uses api 1, jq 1
                      topic "sample-items"

                      get page "https://source.test/api/items?page=0&size=2" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);
            assertEquals(WorkerStatus.COMPLETED, run.awaitEnd().status());

            ObjectNode health = rendered(engineCase.health(run));
            assertEquals(List.of(FIRST, SECOND), engineCase.positions(TOPIC));
            assertEquals(0, health.at(EXPECTED).asInt(), health.toString());
            assertEquals(0, health.at(COMPLETED).asInt(), health.toString());
            assertEquals(0, health.at("/request-info/prefetch-count").asInt(), health.toString());
            assertEquals(0, health.at("/request-info/prefetch-threshold").asInt(), health.toString());
            assertEquals(1, health.at("/request-info/request-count").asInt(), health.toString());
            assertEquals(FIRST, health.at(START_POSITION).asText(), health.toString());
            assertEquals(SECOND, health.at(LAST_POSITION).asText(), health.toString());
            assertEquals("page", health.get("start-function-id").asText(), health.toString());
        }
    }
}
