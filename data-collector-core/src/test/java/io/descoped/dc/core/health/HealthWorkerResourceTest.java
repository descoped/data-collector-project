package io.descoped.dc.core.health;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthWorkerResourceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static final String TOPIC = "topic-1";

    static RunEvent runEvent(UUID workerId) {
        return new RunEvent(new WorkerEvent(workerId, "spec", "test spec"), Instant.now(), new FunctionEvent(workerId, "Feed", "loop"),
                TOPIC, new RunEvent.Settings(Duration.ofSeconds(20), Duration.ofSeconds(15), Map.of("accept", List.of("application/json")), "test-certs", 2, 2));
    }

    static ObjectNode rendered(HealthWorkerResource workerResource) {
        return JSON.convertValue(workerResource.resource(), ObjectNode.class);
    }

    // the server lists a worker in /health before its run has started
    @Test
    void thatAWorkerWhoseRunHasNotStartedDoesNotCountAndStillRenders() {
        UUID workerId = UUID.randomUUID();
        // the first argument says whether the stream is closed
        HealthWorkerResource workerResource = new HealthWorkerResource(workerId, new HealthContentStreamMonitor(() -> false, () -> 0, () -> 0));

        assertTrue(workerResource.isUp().isEmpty());
        assertTrue(rendered(workerResource).has("worker-id"), rendered(workerResource).toString());

        workerResource.getMonitor().runStarted(runEvent(workerId));
        assertTrue(workerResource.isUp().orElseThrow());
    }

    // the rate was written in the JVM's language and read back as a float: a decimal comma (nb_NO, de_DE) failed the
    // worker's health with a NumberFormatException (server-stores-3)
    @Test
    void thatTheHealthIsBuiltUnderADecimalCommaLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.of("nb", "NO"));
            UUID workerId = UUID.randomUUID();
            HealthWorkerMonitor monitor = new HealthWorkerResource(workerId, null).getMonitor();
            RunEvent run = runEvent(workerId);
            // 10 requests over 3 whole seconds
            monitor.runStarted(new RunEvent(run.worker(), Instant.now().minusMillis(3_500), run.start(), run.topic(), run.settings()));
            FunctionEvent get = new FunctionEvent(workerId, "Get", "page");
            for (int i = 0; i < 10; i++) {
                monitor.requestCompleted(get, Duration.ofMillis(5));
            }

            assertEquals(3.34f, monitor.build().requestInfo.averageRequestPerSecond);
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void thatTheMonitorHearsTheEventsOfItsWorkerOnly() {
        UUID workerId = UUID.randomUUID();
        UUID otherWorkerId = UUID.randomUUID();
        HealthWorkerMonitor monitor = new HealthWorkerResource(workerId, null).getMonitor();

        monitor.runStarted(runEvent(otherWorkerId));
        monitor.requestCompleted(new FunctionEvent(otherWorkerId, "Get", "page"), Duration.ofMillis(5));
        PositionEvent other = new PositionEvent(otherWorkerId, TOPIC, "1");
        monitor.positionsReleased(other, other);

        HealthWorkerMonitor.WorkerInfo info = monitor.build();
        assertNull(info.status);
        assertNull(info.name);
        assertEquals(0L, info.requestInfo.requestCount);
        assertNull(info.contentStoreInfo.lastPosition);
    }

    @Test
    void testSerialize() throws Exception {
        UUID workerId = UUID.randomUUID();
        HealthContentStreamMonitor contentStreamMonitor = new HealthContentStreamMonitor(() -> true, () -> 0, () -> 0);
        HealthWorkerResource workerResource = new HealthWorkerResource(workerId, contentStreamMonitor);
        HealthWorkerMonitor workerMonitor = workerResource.getMonitor();
        FunctionEvent get = new FunctionEvent(workerId, "Get", "page");
        FunctionEvent feed = new FunctionEvent(workerId, "Feed", "loop");

        workerMonitor.runStarted(runEvent(workerId));
        for (int i = 0; i < 200; i++) {
            workerMonitor.requestCompleted(get, Duration.ofMillis(300 * 100));
        }
        workerMonitor.attemptFailed(get, 1);
        workerMonitor.pageStarted(feed);
        workerMonitor.positionsExpected(feed, 250);
        workerMonitor.positionsCompleted(feed, 200);
        workerMonitor.positionsReleased(new PositionEvent(workerId, TOPIC, "1"), new PositionEvent(workerId, TOPIC, "200"));

        contentStreamMonitor.updateLastSeen();
        contentStreamMonitor.incrementPaginationDocumentCount();
        contentStreamMonitor.addPaginationDocumentSize(1200);
        contentStreamMonitor.incrementEntryBufferCount();
        contentStreamMonitor.addEntryBufferSize(100);
        contentStreamMonitor.incrementDocumentBufferCount();
        contentStreamMonitor.addDocumentBufferSize(250);
        contentStreamMonitor.addPublishedBufferCount(2);
        contentStreamMonitor.addPublishedPositionCount(1);
        ObjectNode rootNode = JSON.createObjectNode();
        rootNode.set(workerResource.name(), rendered(workerResource));
        String json = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(rootNode);

        assertTrue(json.contains("\"" + TOPIC + "\""), json);
        assertTrue(json.contains("\"test spec\""), json);
        assertEquals("Feed", rootNode.get(workerResource.name()).at("/start-function").asText(), json);
        ObjectNode worker = (ObjectNode) rootNode.get(workerResource.name());
        assertEquals("PT20S", worker.at("/request-info/http-connect-timeout").asText(), json);
        assertEquals("PT15S", worker.at("/request-info/http-request-timeout").asText(), json);
        assertEquals(200, worker.at("/request-info/request-count").asInt(), json);
        assertEquals(30000, worker.at("/request-info/avg-request-duration-millis").asInt(), json);
        assertEquals(1, worker.at("/request-info/retry-on-failure-count").asInt(), json);
        assertEquals(1, worker.at("/request-info/prefetch-count").asInt(), json);
        assertEquals("200", worker.at("/content-stream/last-position").asText(), json);
        assertEquals("test-certs", worker.at("/security/ssl-bundle-name").asText(), json);
    }
}
