package io.descoped.dc.core;

import io.descoped.dc.api.ModelDump;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A built specification is immutable data (plan row 1.2): one specification object runs twice in a row, and in two
 * workers at once, also with a query bound to a variable each worker gives, each run gives the whole stream of the
 * golden run of RecordedSourceTest, and the object's model dump is the same after the runs as before. And the worker refuses what would make a run fail:
 * an execute of a function the specification does not have, and functions that execute each other in a cycle.
 */
@ExtendWith(TestServerExtension.class)
class SharedSpecificationTest {

    static final String GOLDEN_TOPIC = "sample-items";
    static final String FIRST_PAGE = "GET /api/items?page=0&size=2";
    static final List<String> REQUESTS = List.of(FIRST_PAGE, "GET /api/items?page=1&size=2", "GET /api/items?page=2&size=2");
    static final String ORIGIN = "https://api.example.test";

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, ORIGIN, RecordedSourceTest.RECORDING));
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    Worker worker(Specification specification, ContentStore contentStore, String topic) {
        return worker(specification, contentStore, topic, Map.of());
    }

    Worker worker(Specification specification, ContentStore contentStore, String topic, Map<String, Object> variables) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(specification)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .topic(topic);
        variables.forEach(builder::variable);
        return builder.build();
    }

    // what a run published to its topic and page topic is what the golden run published to sample-items: the topic
    // name in the manifests is the only difference
    static void assertGoldenStream(ContentStore contentStore, String topic) throws InterruptedException, IOException {
        assertEquals(Files.readString(Path.of("src/test/resources/golden/sample-items/stream.txt")),
                StreamSnapshot.read(contentStore, topic).replace(topic, GOLDEN_TOPIC), topic);
        assertEquals(Files.readString(Path.of("src/test/resources/golden/sample-items/pages.txt")),
                StreamSnapshot.read(contentStore, topic + "-pages").replace(topic, GOLDEN_TOPIC), topic + "-pages");
    }

    @Test
    @Timeout(60)
    void thatOneSpecificationRunsTwiceInARowAndGivesTheSameStream() throws Exception {
        Specification specification = RecordedSourceTest.specification().end();
        String dump = ModelDump.dump(specification);

        for (String topic : List.of("shared-first", "shared-second")) {
            RecordedSource.reset(RecordedSourceTest.RECORDING);
            try (ContentStore contentStore = store()) {
                worker(specification, contentStore, topic).run();

                assertEquals(REQUESTS, RecordedSource.requests(RecordedSourceTest.RECORDING), topic);
                assertGoldenStream(contentStore, topic);
            }
        }

        assertEquals(dump, ModelDump.dump(specification), "the runs wrote nothing into the specification");
    }

    // the first page is held until both workers have asked for it, so both runs are in flight at once
    @Test
    @Timeout(60)
    void thatTwoWorkersRunAtOnceFromOneSpecificationAndBothGiveTheWholeStream() throws Exception {
        Specification specification = RecordedSourceTest.specification().end();
        String dump = ModelDump.dump(specification);
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        RecordedSource.hold(RecordedSourceTest.RECORDING, "GET", "/api/items?page=0&size=2");

        try (ContentStore contentStore = store()) {
            runAtOnce(worker(specification, contentStore, "shared-one", Map.of()),
                    worker(specification, contentStore, "shared-two", Map.of()));
            assertGoldenStream(contentStore, "shared-one");
            assertGoldenStream(contentStore, "shared-two");
        }

        assertEquals(dump, ModelDump.dump(specification), "the runs wrote nothing into the specification");
    }

    // the entries of a page are split by a query that binds a variable given to each worker, a text to one and a
    // number to the other; each run reads its own value from the one compiled query, and both keep every entry
    @Test
    @Timeout(60)
    void thatTwoWorkersEvaluateABoundQueryAtOnce() throws Exception {
        Specification specification = RecordedSourceTest.specification(
                jqpath(".items[] | select(.name != $skipped)").bind("skipped", "skippedName")).end();
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        RecordedSource.hold(RecordedSourceTest.RECORDING, "GET", "/api/items?page=0&size=2");

        try (ContentStore contentStore = store()) {
            runAtOnce(worker(specification, contentStore, "bound-text", Map.<String, Object>of("skippedName", "none")),
                    worker(specification, contentStore, "bound-number", Map.<String, Object>of("skippedName", 0L)));
            assertGoldenStream(contentStore, "bound-text");
            assertGoldenStream(contentStore, "bound-number");
        }
    }

    // runs two workers at once: the held first page is released when both have asked for it; each asks once
    static void runAtOnce(Worker first, Worker second) throws Exception {
        CompletableFuture<?> firstRun = first.runAsync();
        CompletableFuture<?> secondRun = second.runAsync();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (Collections.frequency(RecordedSource.requests(RecordedSourceTest.RECORDING), FIRST_PAGE) < 2) {
                assertTrue(System.nanoTime() < deadline, () -> "both workers ask for the first page: " + RecordedSource.requests(RecordedSourceTest.RECORDING));
                assertFalse(firstRun.isDone() || secondRun.isDone(), "no run ends before both have asked");
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            RecordedSource.release(RecordedSourceTest.RECORDING);
            CompletableFuture.allOf(firstRun, secondRun).get(30, TimeUnit.SECONDS);
        } finally {
            // a failed wait leaves no run going against the store the test closes
            RecordedSource.release(RecordedSourceTest.RECORDING);
            if (!firstRun.isDone()) {
                first.terminate();
            }
            if (!secondRun.isDone()) {
                second.terminate();
            }
        }

        List<String> requests = RecordedSource.requests(RecordedSourceTest.RECORDING);
        for (String request : REQUESTS) {
            assertEquals(2, Collections.frequency(requests, request), () -> "each worker asks once: " + requests);
        }
    }

    @Test
    void thatAnExecuteOfAnUnknownFunctionIsRefused() {
        SpecificationBuilder builder = Specification.start("UNKNOWN", "an unknown function", "list")
                .function(get("list")
                        .url(ORIGIN + "/list")
                        .pipe(execute("missing")));
        Worker.WorkerBuilder worker = Worker.newBuilder().specification(builder.end());

        PlanException refusal = assertThrows(PlanException.class, worker::build);
        assertEquals(List.of("execute.unknown-function list#0 (executeId)"), codes(refusal));
    }

    // each diagnostic's code, address and field
    static List<String> codes(PlanException refusal) {
        return refusal.diagnostics().stream()
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " (" + diagnostic.field() + ")")
                .toList();
    }

    // a cycle under a ForEach too, whose children the traversal does not see (A4)
    @Test
    void thatFunctionsThatExecuteEachOtherInACycleAreRefused() {
        SpecificationBuilder cycle = Specification.start("CYCLE", "a cycle", "start")
                .function(get("start")
                        .url(ORIGIN + "/start")
                        .pipe(execute("loop")))
                .function(paginate("loop")
                        .iterate(execute("page"))
                        .until(whenVariableIsNull("next")))
                .function(get("page")
                        .url(ORIGIN + "/page")
                        .pipe(forEach(jqpath(".items[]"))
                                .pipe(execute("loop"))));

        Worker.WorkerBuilder worker = Worker.newBuilder().specification(cycle.end());

        PlanException refusal = assertThrows(PlanException.class, worker::build);
        assertEquals(List.of("The functions execute each other in a cycle: loop -> page -> loop"), messages(refusal));

        SpecificationBuilder itself = Specification.start("ITSELF", "a function that executes itself", "self")
                .function(get("self")
                        .url(ORIGIN + "/self")
                        .pipe(execute("self")));
        Worker.WorkerBuilder selfWorker = Worker.newBuilder().specification(itself.end());

        PlanException selfRefusal = assertThrows(PlanException.class, selfWorker::build);
        assertEquals(List.of("The functions execute each other in a cycle: self -> self"), messages(selfRefusal));
    }

    static List<String> messages(PlanException refusal) {
        return refusal.diagnostics().stream().map(Diagnostic::message).toList();
    }
}
