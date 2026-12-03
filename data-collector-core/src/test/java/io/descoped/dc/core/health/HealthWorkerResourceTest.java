package io.descoped.dc.core.health;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.util.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthWorkerResourceTest {

    // the server lists a worker in /health before the worker has set its content stream's monitor
    @Test
    void thatAWorkerWithoutAContentStreamMonitorDoesNotCountAndStillRenders() {
        HealthWorkerResource workerResource = new HealthWorkerResource(UUID.randomUUID());
        workerResource.getMonitor().contentStream().setTopic("topic-1");

        assertTrue(workerResource.isUp().isEmpty());
        ObjectNode rendered = JsonParser.createJsonParser().mapper().convertValue(workerResource.resource(), ObjectNode.class);
        assertTrue(rendered.has("worker-id"), rendered.toString());

        // the first argument says whether the stream is closed
        workerResource.getMonitor().contentStream().setMonitor(new HealthContentStreamMonitor(() -> false, () -> 0, () -> 0));
        assertTrue(workerResource.isUp().orElseThrow());
    }

    @Test
    void testSerialize() {
        HealthWorkerResource workerResource = new HealthWorkerResource(UUID.randomUUID());
        HealthWorkerMonitor workerMonitor = workerResource.getMonitor();

        workerMonitor.setName("test spec");
        workerMonitor.setStartFunction(Paginate.class.getName());
        workerMonitor.setStartFunctionId("loop");

        workerMonitor.setThreadPoolInfo(Map.of("k1", "v1"));

        workerMonitor.security().setSslBundleName("test-certs");

        for (int i = 0; i < 200; i++) {
            workerMonitor.request().incrementCompletedRequestCount();
            workerMonitor.request().addRequestDurationMillisSeconds(300 * 100);
        }
        workerMonitor.request().incrementRequestRetryOnFailureCount();

        workerMonitor.request().incrementPrefetchCount();
        workerMonitor.request().updateTotalExpectedCount(250);
        workerMonitor.request().updateTotalCompletedCount(200);


        workerMonitor.contentStream().setTopic("topic-1");
        workerMonitor.contentStream().setLastPosition("200");
        workerMonitor.contentStream().setMonitor(new HealthContentStreamMonitor(() -> true, () -> 0, () -> 0));

        workerMonitor.contentStream().monitor().updateLastSeen();

        workerMonitor.contentStream().monitor().incrementPaginationDocumentCount();
        workerMonitor.contentStream().monitor().addPaginationDocumentSize(1200);

        workerMonitor.contentStream().monitor().incrementEntryBufferCount();
        workerMonitor.contentStream().monitor().addEntryBufferSize(100);

        workerMonitor.contentStream().monitor().incrementDocumentBufferCount();
        workerMonitor.contentStream().monitor().addDocumentBufferSize(250);

        workerMonitor.contentStream().monitor().addPublishedBufferCount(2);
        workerMonitor.contentStream().monitor().addPublishedPositionCount(1);

        Object resource = workerResource.resource();

        JsonParser jsonParser = JsonParser.createJsonParser();
        ObjectNode rootNode = jsonParser.createObjectNode();
        ObjectNode convertedNode = jsonParser.mapper().convertValue(resource, ObjectNode.class);
        rootNode.set(workerResource.name(), convertedNode);
        String json = jsonParser.toPrettyJSON(rootNode);

        System.out.printf("%s%n", json);
        assertTrue(json.contains("\"topic-1\""), json);
        assertTrue(json.contains("\"test spec\""), json);
    }
}
