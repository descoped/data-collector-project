package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/*
 * Pins of what one run reports: the worker's health JSON, which the health monitor builds from the engine's events,
 * with every property name and the values that do not depend on time or on the machine, and the values of the "type"
 * label of the node metrics. The run is RecordedSourceTest's specification (three pages of 2, 1 and 0 entries), with
 * the monitor added to the engine observers as the server adds it (WorkerService).
 *
 * Run with -Dgolden.update=true to rewrite the golden file after a deliberate change, and read its diff.
 */
@ExtendWith(TestServerExtension.class)
class WorkerHealthPinTest {

    static final Path GOLDEN = Path.of("src/test/resources/golden/health/worker.txt");
    static final String MASK = "*";
    // values of time, of the machine (the pool follows the processor count) and of how the releases were batched
    static final Set<String> VOLATILE = Set.of(
            "worker-id", "started", "ended", "duration",
            "request-info.avg-requests-per-second",
            "content-stream.last-seen",
            "content-stream.last-published-buffer-count",
            "thread-pool.core-pool-size", "thread-pool.maximum-pool-size");
    static final Pattern NODE_DURATION_COUNT = Pattern.compile("dc_node_duration_count\\{type=\"([^\"]+)\"} (\\S+)");

    @Inject
    TestServer testServer;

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

    static Map<String, Double> nodeDurationCounts() {
        Map<String, Double> counts = new TreeMap<>();
        MetricSamples.text().lines().forEach(line -> {
            Matcher matcher = NODE_DURATION_COUNT.matcher(line);
            if (matcher.matches()) {
                counts.put(matcher.group(1), Double.parseDouble(matcher.group(2)));
            }
        });
        return counts;
    }

    @Test
    @Timeout(60)
    void thatARunReportsThisHealthJsonAndTheseNodeTypes() throws Exception {
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.example.test", RecordedSourceTest.RECORDING));
        AtomicReference<HealthWorkerResource> health = new AtomicReference<>();
        // the metrics are the JVM's: this holds while test classes run one after another and no other worker runs
        Map<String, Double> before = nodeDurationCounts();
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(RecordedSourceTest.specification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(new WorkerObserver(observable -> {
                        health.set(new HealthWorkerResource(observable.workerId(), contentStore.monitor()));
                        EngineObservers.instance().add(health.get().getMonitor());
                    }, (observable, status) -> EngineObservers.instance().remove(health.get().getMonitor())))
                    .build()
                    .run();
        }

        assertNotNull(health.get(), "the start observer registered the monitor");
        TreeMap<String, String> leaves = new TreeMap<>();
        leaves("", JsonParser.createJsonParser().mapper().valueToTree(health.get().resource()), leaves);
        StringBuilder text = new StringBuilder();
        leaves.forEach((path, value) -> text.append(path).append(" = ").append(value).append('\n'));
        StreamSnapshot.assertGolden(text.toString(), GOLDEN);

        // the run's types are those whose count rose
        Map<String, Double> after = nodeDurationCounts();
        List<String> types = after.keySet().stream()
                .filter(type -> after.get(type) > before.getOrDefault(type, 0d))
                .toList();
        assertEquals(List.of("AddContent", "Eval", "Execute", "Get", "HttpStatusValidation", "JqPath", "NextPage", "Paginate",
                "Parallel", "Publish", "Sequence", "WhenVariableIsNull"), types, "the type label of dc_node_duration in one run");
    }
}
