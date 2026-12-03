package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Defects of the engine that were found by reading, reproduced (plan row 0.5c). Each test pins the defect as it is,
 * so the row that fixes it changes the test on purpose. C4 is in EngineShapePinsTest; N7 and K2 need the server module
 * (DisagreeingMarksPinTest, SharedTopicPinTest). C9 and C10 are fixed (plan row 0.6): their tests now hold the fix.
 *
 * - C3: a paginate without prefetchThreshold (the default, 0) never reads ahead, so it stops after a first page that
 *   is not the last, and waits for ever. C6 shows too: terminate() does not end the wait.
 * - C5: a position that stores no content is never completed. The positions after it stay buffered and are dropped
 *   at the end, and the run still reports COMPLETED.
 * - C9: the steps after a failed step of an operation ran on. Now the first failure ends the operation.
 * - C10: a start observer that throws left the observers before it without their finish. Now each observer that
 *   started hears the end.
 */
@ExtendWith(TestServerExtension.class)
class DefectPinsTest {

    static final String ORIGIN = "https://api.example.test";
    static final String ITEMS = ".items[]";
    static final String ID = ".id";
    static final String POSITION = "position";
    static final String POSITION_EXPRESSION = "${position}";
    static final String POSITION_LINE = "position ";
    static final String SPECIFICATION_LABEL = "specification";

    @Inject
    TestServer testServer;

    Map<String, String> configuration(String recording) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, ORIGIN, recording));
        return configuration;
    }

    static List<String> positions(ContentStore contentStore, String topic) throws InterruptedException {
        return StreamSnapshot.read(contentStore, topic).lines().filter(line -> line.startsWith(POSITION_LINE)).toList();
    }

    // RecordedSourceTest's specification (pages of 2, 1 and 0 entries) without its prefetchThreshold
    static SpecificationBuilder pagesWithoutReadAhead() {
        return Specification.start("C3", "no read-ahead", "loop")
                .configure(context()
                        .topic("c3")
                        .variable("nextPage", "${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}"))
                .function(paginate("loop")
                        .variable("fromPage", "${nextPage}")
                        .addPageContent("fromPage")
                        .iterate(execute("page"))
                        .until(whenVariableIsNull("nextPage")))
                .function(get("page")
                        .url(ORIGIN + "/api/items?page=${fromPage}&size=2")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                        .pipe(nextPage().output("nextPage", eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")))
                        .pipe(parallel(jqpath(ITEMS))
                                .variable(POSITION, jqpath(ID))
                                .pipe(addContent(POSITION_EXPRESSION, "item"))
                                .pipe(publish(POSITION_EXPRESSION)))
                        .returnVariables("nextPage"));
    }

    // the hang is pinned by a bounded fact: the first page is published, and two seconds later (two rounds of the
    // paginate's wait) the source has still seen one request and the worker still runs. Only an interrupt ends it.
    @Test
    @Timeout(60)
    void thatAPaginateWithoutReadAheadStopsAfterItsFirstPage() throws Exception {
        String recording = RecordedSourceTest.RECORDING;
        RecordedSource.reset(recording);
        Map<String, String> configuration = configuration(recording);
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(pagesWithoutReadAhead())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread thread = new Thread(() -> {
                try {
                    worker.run();
                } catch (RuntimeException e) {
                    failure.set(e);
                }
            }, "paginate-without-read-ahead");
            thread.start();
            try {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                while (positions(contentStore, "c3").size() < 2 && System.nanoTime() < deadline) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
                }
                assertEquals(List.of("position 1001", "position 1002"), positions(contentStore, "c3"), "the first page is published");

                thread.join(2000);
                assertTrue(thread.isAlive(), "the worker waits for a page nobody fetches");
                assertEquals(List.of("GET /api/items?page=0&size=2"), RecordedSource.requests(recording), "the second page is never asked for");

                worker.terminate();
                thread.join(2000);
                assertTrue(thread.isAlive(), "terminate() does not end the wait (C6)");
            } finally {
                thread.interrupt();
                thread.join(TimeUnit.SECONDS.toMillis(20));
            }
            assertFalse(thread.isAlive(), "an interrupt ends the wait");
            assertNotNull(failure.get(), "the interrupt ends the run with a failure");
            assertInstanceOf(InterruptedException.class, failure.get().getCause());
        }
    }

    // three items; the second has no parts, so nothing is stored at 1002. The part of 1003 is fetched and buffered,
    // and never published.
    @Test
    @Timeout(60)
    void thatAPositionWithoutContentHoldsBackEveryPositionAfterIt() throws Exception {
        String recording = "defects";
        RecordedSource.reset(recording);
        Map<String, String> configuration = configuration(recording);
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(Specification.start("C5", "a position without content", "list")
                            .configure(context().topic("c5"))
                            .function(get("list")
                                    .url(ORIGIN + "/c5/list")
                                    .validate(status().success(200))
                                    .pipe(sequence(jqpath(ITEMS)).expected(jqpath(ID)))
                                    .pipe(parallel(jqpath(ITEMS))
                                            .variable(POSITION, jqpath(ID))
                                            .pipe(forEach(jqpath(".parts[]"))
                                                    .pipe(execute("part").inputVariable("name", jqpath(".name"))))
                                            .pipe(publish(POSITION_EXPRESSION))))
                            .function(get("part")
                                    .url(ORIGIN + "/c5/part/${name}")
                                    .validate(status().success(200))
                                    .pipe(addContent(POSITION_EXPRESSION, "part"))))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(new WorkerObserver(observable -> events.add("start"), (observable, outcome) -> events.add("finish " + outcome)))
                    .build()
                    .run();

            List<String> requests = RecordedSource.requests(recording);
            assertEquals(1, Collections.frequency(requests, "GET /c5/part/c"), () -> "the part of 1003 is fetched: " + requests);
            assertEquals(List.of("position 1001"), positions(contentStore, "c5"), "1002 has no content, and 1003 is dropped with it");
            assertEquals(List.of("start", "finish COMPLETED"), events, "the run reports COMPLETED");
        }
    }

    // the first step of "list" asks for a part the source does not have (404, refused by validation on each attempt),
    // so the operation fails there: the step after it is not run, and the refusal is the cause of the failure
    @Test
    @Timeout(60)
    void thatTheFirstFailedStepEndsTheOperation() {
        String recording = "defects";
        RecordedSource.reset(recording);
        Map<String, String> configuration = configuration(recording);
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(Specification.start("C9", "a step after a failed step", "list")
                            .configure(context().topic("c9"))
                            .function(get("list")
                                    .url(ORIGIN + "/c5/list")
                                    .validate(status().success(200))
                                    .pipe(execute("part").inputVariable("name", jqpath(".items[0].id")))
                                    .pipe(execute("part").inputVariable("name", jqpath(".items[0].parts[0].name"))))
                            .function(get("part")
                                    .url(ORIGIN + "/c5/part/${name}")
                                    .validate(status().success(200))))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build();

            RuntimeException failure = assertThrows(RuntimeException.class, worker::run);

            Throwable noResponse = EngineShapePinsTest.noResponse(failure);
            assertNotNull(noResponse, () -> "the request that was refused on every attempt fails the run: " + failure);
            assertNotNull(noResponse.getCause(), "with the last refusal as its cause (C7)");
            List<String> requests = RecordedSource.requests(recording);
            assertEquals(3, Collections.frequency(requests, "MISS GET /c5/part/1001"), () -> "three attempts: " + requests);
            assertEquals(0, Collections.frequency(requests, "GET /c5/part/a"), () -> "the step after the failed one is not run: " + requests);
        }
    }

    // the finishes the engine has counted for the specification C10, of every outcome
    static double finished() {
        return List.of("COMPLETED", "FAILED", "CANCELED").stream()
                .mapToDouble(outcome -> MetricSamples.value("dc_worker_finished_total", new String[]{SPECIFICATION_LABEL, "status"}, new String[]{"C10", outcome}))
                .sum();
    }

    // the second observer throws at start: the first has started and is told that the run failed, and so is the
    // engine's own observer, which is before both. The one that threw never started, so it hears nothing. Before, no
    // observer heard the end, and the server kept the specification as running until it was restarted (C10)
    @Test
    @Timeout(60)
    void thatAStartObserverThatThrowsStillEndsTheRunForTheObserversBeforeIt() {
        String recording = "defects";
        RecordedSource.reset(recording);
        Map<String, String> configuration = configuration(recording);
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        String[] label = {SPECIFICATION_LABEL};
        String[] value = {"C10"};
        double startedBefore = MetricSamples.value("dc_worker_started_total", label, value);
        double finishedBefore = finished();
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(Specification.start("C10", "a start observer that throws", "list")
                            .configure(context().topic("c10"))
                            .function(get("list").url(ORIGIN + "/c5/list")))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(new WorkerObserver(observable -> events.add("first start"), (observable, outcome) -> events.add("first finish " + outcome)))
                    .workerObserver(new WorkerObserver(observable -> {
                        throw new IllegalStateException("the second start observer fails");
                    }, (observable, outcome) -> events.add("second finish " + outcome)))
                    .build();

            IllegalStateException failure = assertThrows(IllegalStateException.class, worker::run);
            assertEquals("the second start observer fails", failure.getMessage());
            assertEquals(List.of("first start", "first finish FAILED"), events, "the observer that started hears the end, the one that threw does not");
            assertEquals(List.of(), RecordedSource.requests(recording), "the specification never ran");
            assertEquals(1, MetricSamples.value("dc_worker_started_total", label, value) - startedBefore, "the engine counted the start");
            assertEquals(1, finished() - finishedBefore, "and the finish");
        }
    }

    // a finish observer that throws an Error does not keep the observers before it from hearing the end; the Error
    // reaches the caller as it is
    @Test
    @Timeout(60)
    void thatAFinishObserverThatThrowsAnErrorStillEndsTheRunForTheObserversBeforeIt() {
        String recording = "defects";
        RecordedSource.reset(recording);
        Map<String, String> configuration = configuration(recording);
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(Specification.start("C10-ERROR", "a finish observer that throws an Error", "list")
                            .configure(context().topic("c10-error"))
                            .function(get("list").url(ORIGIN + "/c5/list")))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(new WorkerObserver(observable -> events.add("first start"), (observable, outcome) -> events.add("first finish " + outcome)))
                    .workerObserver(new WorkerObserver(observable -> events.add("second start"), (observable, outcome) -> {
                        throw new LinkageError("the second finish observer fails");
                    }))
                    .build();

            LinkageError failure = assertThrows(LinkageError.class, worker::run);
            assertEquals("the second finish observer fails", failure.getMessage());
            assertEquals(List.of("first start", "second start", "first finish COMPLETED"), events, "the first observer hears the end");
        }
    }
}
