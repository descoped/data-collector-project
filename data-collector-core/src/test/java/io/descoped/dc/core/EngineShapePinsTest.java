package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.GetBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.statusCode;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of engine shapes the golden runs do not reach (plan row 0.5b), on the code as it is, defects included: a later
 * row that changes one of them changes its pin on purpose. The source is a made-up recording, recorded/shapes, so the
 * tests run offline. Other shapes of the row are pinned by golden runs: a paginate behind a Post and an Execute that
 * resumes from its page position (TollGoldenRunTest, MoveItGoldenRunTest), a paginate inside a step of a GET and the
 * flow without a paginate, stopped and resumed (BrregGoldenRunTest), the JWT grant (JwtGrantPinTest).
 *
 * - N2: a GET puts its retryWhile rule in the context state and every nested context copies it, so a GET under it
 *   follows the rule too. The test also shows C4: with the rule in the state, an answer that fails validation on every
 *   attempt is used as if it had passed.
 * - N5: what addContent stores is decided by the path to it. One function gives the item when a paginate reaches it,
 *   and the whole answer when a parallel entry reaches it through an execute.
 * - C11: a worker topic that differs from the specification's. The first node that runs writes the worker's topic
 *   over the specification's, so publishing follows the worker's topic; what is read before that (the producers, the
 *   committed positions, and a paginate's variables) follows the specification's.
 */
@ExtendWith(TestServerExtension.class)
class EngineShapePinsTest {

    static final String RECORDING = "shapes";
    static final String ORIGIN = "https://api.example.test";
    static final String ITEMS = ".items[]";
    static final String ID = ".id";
    static final String POSITION = "position";
    static final String POSITION_EXPRESSION = "${position}";
    static final String ENTRY = "entry";
    static final String POSITION_LINE = "position ";
    static final String ENTRY_LINE = "  content entry ";
    static final String MANIFEST_LINE = "  manifest ";
    static final int RETRY_WHILE_WAIT_MILLIS = 50;

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, ORIGIN, RECORDING));
        return configuration;
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // one run on a given store, which stays open; a null worker topic leaves the specification's
    void run(SpecificationBuilder specification, ContentStore contentStore, String workerTopic) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(specification)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (workerTopic != null) {
            builder.topic(workerTopic);
        }
        builder.build().run();
    }

    static List<String> lines(String snapshot, String prefix) {
        return snapshot.lines().filter(line -> line.startsWith(prefix)).toList();
    }

    static List<String> positions(ContentStore contentStore, String topic) throws InterruptedException {
        return lines(StreamSnapshot.read(contentStore, topic), POSITION_LINE).stream()
                .map(line -> line.substring(POSITION_LINE.length()))
                .toList();
    }

    // the failure of a request that got no response it could use, wherever it is in the chain of causes
    static Throwable noResponse(Throwable failure) {
        Throwable cause = failure;
        while (cause != null && !String.valueOf(cause.getMessage()).startsWith("No response received")) {
            cause = cause.getCause();
        }
        return cause;
    }

    // "list" has the rule, "doc" under it has none. The document of 1002 answers 404, then 500. The 404 is waited on
    // and asked again, which only the rule does (a 404 that failed validation would be one of the three attempts, and
    // the run would fail after three requests). Then 500 fails validation on each of the three attempts, and the run
    // fails at that entry with the refusal as the cause; before, the last answer was stored as the document (C4).
    @Test
    @Timeout(60)
    void thatAGetUnderAGetWithRetryWhileFollowsTheRuleToo() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            SpecificationBuilder specification = Specification.start("SHAPES", "nested retryWhile", "list")
                    .configure(context().topic("n2"))
                    .function(get("list")
                            .url(ORIGIN + "/n2/list")
                            .retryWhile(statusCode().is(404, TimeUnit.MILLISECONDS, RETRY_WHILE_WAIT_MILLIS))
                            .validate(status().success(200))
                            .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                            .pipe(parallel(jqpath(ITEMS))
                                    .variable(POSITION, jqpath(ID))
                                    .pipe(addContent(POSITION_EXPRESSION, ENTRY))
                                    .pipe(execute("doc").inputVariable("id", jqpath(ID)))
                                    .pipe(publish(POSITION_EXPRESSION))))
                    .function(get("doc")
                            .url(ORIGIN + "/n2/doc/${id}")
                            .validate(status().success(200))
                            .pipe(addContent(POSITION_EXPRESSION, "doc")));

            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(specification, contentStore, null));

            Throwable noResponse = noResponse(failure);
            assertNotNull(noResponse, () -> "the request that was refused on every attempt fails the run: " + failure);
            Throwable refusal = noResponse.getCause();
            assertNotNull(refusal, "and the last refusal is its cause (C7)");
            assertTrue(String.valueOf(refusal.getMessage()).contains("500"), () -> "the refusal names the status: " + refusal);

            List<String> requests = RecordedSource.requests(RECORDING);
            assertEquals(1, Collections.frequency(requests, "GET /n2/list"), requests::toString);
            assertEquals(1, Collections.frequency(requests, "GET /n2/doc/1001"), requests::toString);
            assertEquals(4, Collections.frequency(requests, "GET /n2/doc/1002"),
                    () -> "one 404 the inherited rule waits on, then 500 on each of three attempts: " + requests);

            String snapshot = StreamSnapshot.read(contentStore, "n2");
            assertEquals(List.of("position 1001"), lines(snapshot, POSITION_LINE), "the entry before it is published, the refused one is not");
            assertFalse(snapshot.contains("\"statusCode\":500"), "the refused answer is not stored");
        }
    }

    // an answer with no items is the end of the stream: not a failure, and the steps after the sequence are not run
    // on the empty answer (before row 0.6 they were)
    @Test
    @Timeout(60)
    void thatAnEndOfStreamEndsTheStepsWithoutFailingTheRun() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(Specification.start("SHAPES", "end of stream", "empty")
                    .configure(context().topic("eos"))
                    .function(get("empty")
                            .url(ORIGIN + "/c11/items?from=1002")
                            .validate(status().success(200))
                            .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                            .pipe(execute("after")))
                    .function(get("after")
                            .url(ORIGIN + "/n5/list")
                            .validate(status().success(200))), contentStore, null);

            assertEquals(List.of("GET /c11/items?from=1002"), RecordedSource.requests(RECORDING), "the step after the sequence is not run");
        }
    }

    // the function both specifications share: a list split into entries, each stored under "entry"
    static GetBuilder list() {
        return get("list")
                .url(ORIGIN + "/n5/list")
                .validate(status().success(200))
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                .pipe(parallel(jqpath(ITEMS))
                        .variable(POSITION, jqpath(ID))
                        .pipe(addContent(POSITION_EXPRESSION, ENTRY))
                        .pipe(publish(POSITION_EXPRESSION)));
    }

    @Test
    @Timeout(60)
    void thatOneFunctionStoresTheItemUnderAPaginateAndTheWholeAnswerUnderAParallelEntry() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(Specification.start("SHAPES", "list under a paginate", "loop")
                    .configure(context().topic("n5-paginate"))
                    .function(paginate("loop")
                            .variable("fromPage", "0")
                            .iterate(execute("list"))
                            .until(whenVariableIsNull("next")))
                    .function(list()), contentStore, null);

            String snapshot = StreamSnapshot.read(contentStore, "n5-paginate");
            assertEquals(List.of("position 1001", "position 1002"), lines(snapshot, POSITION_LINE));
            List<String> entries = lines(snapshot, ENTRY_LINE);
            assertEquals(2, entries.size(), snapshot);
            assertTrue(entries.stream().allMatch(line -> line.endsWith(" 13 bytes")), () -> "each entry is its item: " + entries);
            assertEquals(2, lines(snapshot, MANIFEST_LINE).stream().filter(line -> line.contains("\"resource-type\":\"entry\"")).count(), snapshot);
        }

        try (ContentStore contentStore = store()) {
            run(Specification.start("SHAPES", "list under a parallel entry", "outer")
                    .configure(context().topic("n5-parallel"))
                    .function(get("outer")
                            .url(ORIGIN + "/n5/outer")
                            .validate(status().success(200))
                            .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                            .pipe(parallel(jqpath(ITEMS))
                                    .variable(POSITION, jqpath(ID))
                                    .pipe(addContent(POSITION_EXPRESSION, "outer"))
                                    .pipe(execute("list"))
                                    .pipe(publish(POSITION_EXPRESSION))))
                    .function(list()), contentStore, null);

            String snapshot = StreamSnapshot.read(contentStore, "n5-parallel");
            assertEquals(List.of("position 2001", "position 1001", "position 1002"), lines(snapshot, POSITION_LINE));
            List<String> entries = lines(snapshot, ENTRY_LINE);
            assertEquals(2, entries.size(), snapshot);
            assertTrue(entries.stream().allMatch(line -> line.endsWith(" 44 bytes")), () -> "each entry is the whole list: " + entries);
            assertEquals(entries.get(0), entries.get(1), "both positions hold the same bytes");
            assertEquals(2, lines(snapshot, MANIFEST_LINE).stream()
                    .filter(line -> line.contains("\"content-key\":\"entry\"") && line.contains("\"resource-type\":\"document\""))
                    .count(), snapshot);
        }
    }

    // the specification starts with a GET, whose URL reads the resume mark. Two runs: the second asks from the last
    // position of the worker's topic, and the specification's topic stays empty.
    @Test
    @Timeout(60)
    void thatAfterAGetTheWorkersTopicIsPublishedToAndResumedFrom() throws Exception {
        RecordedSource.reset(RECORDING);
        SpecificationBuilder specification = Specification.start("SHAPES", "worker topic, get", "items")
                .configure(context().topic("c11-specification"))
                .function(get("items")
                        .url(ORIGIN + "/c11/items?from=${contentStream.lastOrInitialPosition(0)}")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable(POSITION, jqpath(ID))
                                .pipe(addContent(POSITION_EXPRESSION, ENTRY))
                                .pipe(publish(POSITION_EXPRESSION))));
        try (ContentStore contentStore = store()) {
            run(specification, contentStore, "c11-worker");
            run(specification, contentStore, "c11-worker");

            assertEquals(List.of("GET /c11/items?from=0", "GET /c11/items?from=1002"), RecordedSource.requests(RECORDING));
            assertEquals(List.of("1001", "1002"), positions(contentStore, "c11-worker"));
            assertEquals(List.of(), positions(contentStore, "c11-specification"));
        }
    }

    // the specification starts with a paginate, which evaluates the specification's variables before any node has
    // written the worker's topic over the specification's: the resume mark is read from the specification's topic,
    // which stays empty, so the second run asks from 0 again. The committed positions were read from that topic too,
    // so nothing stops the second run from publishing the same positions again.
    @Test
    @Timeout(60)
    void thatAPaginateReadsItsResumeMarkFromTheSpecificationsTopicAndPublishesToTheWorkers() throws Exception {
        RecordedSource.reset(RECORDING);
        SpecificationBuilder specification = Specification.start("SHAPES", "worker topic, paginate", "loop")
                .configure(context()
                        .topic("c11-paginate-specification")
                        .variable("from", "${contentStream.lastOrInitialPosition(0)}"))
                .function(paginate("loop")
                        .variable("fromPosition", "${from}")
                        .iterate(execute("items"))
                        .until(whenVariableIsNull("next")))
                .function(get("items")
                        .url(ORIGIN + "/c11/items?from=${fromPosition}")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable(POSITION, jqpath(ID))
                                .pipe(addContent(POSITION_EXPRESSION, ENTRY))
                                .pipe(publish(POSITION_EXPRESSION))));
        try (ContentStore contentStore = store()) {
            run(specification, contentStore, "c11-paginate-worker");
            run(specification, contentStore, "c11-paginate-worker");

            assertEquals(List.of("GET /c11/items?from=0", "GET /c11/items?from=0"), RecordedSource.requests(RECORDING));
            assertEquals(List.of("1001", "1002", "1001", "1002"), positions(contentStore, "c11-paginate-worker"));
            assertEquals(List.of(), positions(contentStore, "c11-paginate-specification"));
        }
    }
}
