package io.descoped.dc.server.task;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.core.health.HealthWorkerHistoryResource;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Finding K2 (plan rows 0.5c and 0.6): the server gives every task the same store and the store keys what it buffers
 * by topic, so a topic has one writer. A second specification on a topic a running one writes to is refused, as a
 * second run of the same specification is. Before, both ran, and the first to end discarded what the other had
 * buffered.
 *
 * The slow specification buffers "entry" at position 1 and then asks for a document, whose answer the recorded source
 * holds back. Meanwhile the quick one, on the same topic, is refused. Then the answer is released: the slow one buffers
 * "doc" and publishes position 1 with both. When it has ended, the topic is free and the quick one runs.
 */
@ExtendWith(TestServerExtension.class)
class SharedTopicPinTest {

    static final String RECORDING = "shared-topic";
    static final String TOPIC = "k2";
    static final String SLOW = "K2-SLOW";
    static final String QUICK = "K2-QUICK";
    static final String ITEMS = ".items[]";
    static final String ID = ".id";
    static final String POSITION = "position";
    static final String POSITION_EXPRESSION = "${position}";
    static final String ENTRY = "entry";
    static final String LIST = "list";

    @Inject
    TestServer testServer;

    String url(String target) {
        return RecordedSource.baseURL(testServer, RECORDING) + target;
    }

    SpecificationBuilder slow() {
        return Specification.start(SLOW, "held back at its document", LIST)
                .configure(context().topic(TOPIC))
                .function(get(LIST)
                        .url(url("/list/1"))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable(POSITION, jqpath(ID))
                                .pipe(addContent(POSITION_EXPRESSION, ENTRY))
                                .pipe(execute("doc"))
                                .pipe(publish(POSITION_EXPRESSION))))
                .function(get("doc")
                        .url(url("/doc"))
                        .pipe(addContent(POSITION_EXPRESSION, "doc")));
    }

    SpecificationBuilder quick() {
        return Specification.start(QUICK, "from start to end at once", LIST)
                .configure(context().topic(TOPIC))
                .function(get(LIST)
                        .url(url("/list/2"))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable(POSITION, jqpath(ID))
                                .pipe(addContent(POSITION_EXPRESSION, ENTRY))
                                .pipe(publish(POSITION_EXPRESSION))));
    }

    // a specification whose topic is the page topic of the others
    SpecificationBuilder onThePageTopic() {
        return Specification.start("K2-PAGES", "on the page topic", LIST)
                .configure(context().topic(TOPIC + "-pages"))
                .function(get(LIST).url(url("/list/2")));
    }

    static boolean awaitEnd(WorkerService workerService, String specificationId) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (workerService.list().stream().anyMatch(task -> task.specificationId.equals(specificationId))) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        return true;
    }

    // each position's content keys, in the order of the stream
    static Map<String, List<String>> contentKeys(String snapshot) {
        Map<String, List<String>> keys = new LinkedHashMap<>();
        String position = null;
        for (String line : snapshot.lines().toList()) {
            if (line.startsWith("position ")) {
                position = line.substring("position ".length());
                keys.put(position, new ArrayList<>());
            } else if (line.startsWith("  content ")) {
                keys.get(position).add(line.split(" ")[3]);
            }
        }
        return keys;
    }

    @Test
    @Timeout(60)
    void thatASecondSpecificationOnATopicThatIsWrittenIsRefused() throws Exception {
        RecordedSource.reset(RECORDING);
        RecordedSource.hold(RECORDING, "GET", "/doc");
        HealthResourceFactory health = HealthResourceFactory.create();
        ContentStoreComponent store = ContentStoreComponent.create(testServer.getConfiguration());
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),health, null, store);
        try {
            assertNotNull(workerService.createOrRejectTask(slow().end()));
            assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the slow specification has buffered its entry and waits for its document");

            assertNull(workerService.createOrRejectTask(quick().end()), "the topic has a writer, so the second specification is refused");
            assertNull(workerService.createOrRejectTask(onThePageTopic().end()), "and so is one that would write to its page topic");
            assertEquals(List.of(SLOW), workerService.list().stream().map(task -> task.specificationId).toList());
            RecordedSource.release(RECORDING);
            assertTrue(awaitEnd(workerService, SLOW), "the slow specification ends");

            assertNotNull(workerService.createOrRejectTask(quick().end()), "the topic is free again");
            assertTrue(awaitEnd(workerService, QUICK), "the quick specification ends");
        } finally {
            // a failure above leaves nothing held and no task running on the shared test server
            RecordedSource.release(RECORDING);
            workerService.stop();
        }

        ContentStore contentStore = store.getDelegate();
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("1", List.of("doc", ENTRY));
        expected.put("2", List.of(ENTRY));
        assertEquals(expected, contentKeys(StreamSnapshot.read(contentStore, TOPIC)), "each position has all it buffered");

        JsonNode history = JsonParser.createJsonParser().mapper().valueToTree(health.getHealthResource(HealthWorkerHistoryResource.class).resource());
        // the history lists the latest first
        assertEquals(List.of(QUICK, SLOW), history.findValuesAsText("specificationId"));
        assertEquals(List.of("COMPLETED", "COMPLETED"), history.findValuesAsText("status"));
    }
}
