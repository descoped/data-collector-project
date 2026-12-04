package io.descoped.dc.samples.engine;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * Pins of what a run does with a content store it makes itself (a worker built without one), on the engine as it is:
 * the store is made when the worker is built; at the end of the run the topic's unpublished content is discarded, the
 * topic and its page topic are closed, then the store, and the worker observers hear the end last; the same when the
 * run fails. With keepContentStoreOpenOnWorkerCompletion the topics and the store stay open. RunEndPinsTest (core)
 * pins the order for a store given to the worker, and where the pool and the HTTP client stop in it.
 *
 * The store is the provider "recording" (RecordingContentStoreInitializer), registered in this module's test
 * resources: a worker makes its store through the service loader, which in core's tests (patched into its named
 * module) does not read META-INF/services.
 */
class RunEndMadeStorePinTest {

    static final String ORIGIN = "https://api.example.test";
    static final String TOPIC = "events";
    static final String ITEMS = ".items[]";
    static final String NEXT_PAGE = "nextPage";
    static final String FROM_PAGE = "fromPage";
    static final String POSITION = "${position}";
    static final String PRODUCER = "producer ";
    static final String CLOSE_TOPIC = "closeTopic ";
    static final String DISCARD = "discard ";
    static final String MADE = "made";
    static final String PAGES_TOPIC = TOPIC + "-pages";

    @BeforeEach
    void reset() {
        RecordingContentStoreInitializer.CALLS.clear();
    }

    // pages under the path: each entry is stored and published, each complete page committed, and the next page read
    // once every entry of a page is published. OldEngineEventsPinsTest#pages of data-collector-core builds the same
    // specification; both go with today's engine
    static SpecificationBuilder pages(String path) {
        return Specification.start("EVENTS", "events", "loop")
                .configure(context().topic(TOPIC).variable(NEXT_PAGE, "0"))
                .function(paginate("loop")
                        .variable(FROM_PAGE, "${nextPage}")
                        .addPageContent(FROM_PAGE)
                        .iterate(execute("page"))
                        .prefetchThreshold(1)
                        .until(whenVariableIsNull(NEXT_PAGE)))
                .function(get("page")
                        .url(ORIGIN + path + "?page=${fromPage}")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(".id")))
                        .pipe(nextPage().output(NEXT_PAGE, eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent(POSITION, "item"))
                                .pipe(publish(POSITION)))
                        .returnVariables(NEXT_PAGE));
    }

    // the source's origin sent to the source on localhost; one worker thread; no wait between attempts
    static Map<String, String> configuration(PinSource source) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "recording");
        configuration.put("data.collector.worker.threads", "1");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", ORIGIN + "=" + source.url());
        return configuration;
    }

    static Worker worker(PinSource source, String path, boolean keepContentStoreOpen) {
        Map<String, String> configuration = configuration(source);
        return Worker.newBuilder()
                .specification(pages(path))
                .configuration(configuration)
                .keepContentStoreOpenOnWorkerCompletion(keepContentStoreOpen)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, status) -> RecordingContentStoreInitializer.CALLS.add("finish " + status)))
                .build();
    }

    @Test
    @Timeout(60)
    void thatARunClosesTheStoreItMadeAfterItsTopics() {
        try (PinSource source = new PinSource()) {
            worker(source, "/items", false).run();
        }
        assertEquals(List.of(MADE, PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, DISCARD + TOPIC,
                CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + PAGES_TOPIC, "close", "finish COMPLETED"), RecordingContentStoreInitializer.calls());
    }

    @Test
    @Timeout(60)
    void thatAFailedRunClosesTheStoreItMadeAfterItsTopics() {
        try (PinSource source = new PinSource()) {
            Worker worker = worker(source, "/refused/items", false);
            assertThrows(RuntimeException.class, worker::run);
        }
        assertEquals(List.of(MADE, PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, DISCARD + TOPIC,
                CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + PAGES_TOPIC, "close", "finish FAILED"), RecordingContentStoreInitializer.calls());
    }

    @Test
    @Timeout(60)
    void thatARunThatKeepsItsStoreOpenClosesNeitherTheTopicsNorTheStore() {
        try (PinSource source = new PinSource()) {
            worker(source, "/items", true).run();
        }
        assertEquals(List.of(MADE, PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, DISCARD + TOPIC, "finish COMPLETED"),
                RecordingContentStoreInitializer.calls());
    }
}
