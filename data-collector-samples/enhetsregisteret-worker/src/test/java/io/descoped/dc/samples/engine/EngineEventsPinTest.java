package io.descoped.dc.samples.engine;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the events one run gives the engine observers and the worker observers, on the engine as it is: the event
 * types, in order, with the fields that tell them apart (a node's type and id, a request's location, a topic, a
 * position, a count), not times or durations. The run is two pages of two entries and an empty last page; the failing
 * run's second page is refused on each of its three attempts. The worker has one thread, so the events of its pool
 * come in one order; the events heard on the thread that runs the worker are listed apart from those of the pool,
 * and the ends of the requests, which the HTTP client's threads report, are counted apart. The events are in golden
 * files: run with -Dgolden.update=true to rewrite them after a deliberate change, and read their diff.
 *
 * The test is here and not with the engine in data-collector-core: an engine observer is found with the service
 * loader, which in core's tests (patched into its named module) does not read META-INF/services. This module is on the
 * class path, so RecordingEngineObserver is registered in its test resources. EngineObserverMetricsTest (core) counts
 * the same events through the Prometheus observer; WorkerHealthPinTest pins the health a run reports.
 */
class EngineEventsPinTest {

    static final String ORIGIN = "https://api.example.test";
    static final String TOPIC = "events";
    static final String ITEMS = ".items[]";
    static final String NEXT_PAGE = "nextPage";
    static final String FROM_PAGE = "fromPage";
    static final String POSITION = "${position}";
    static final Path GOLDEN = Path.of("src/test/resources/golden/events");

    // pages under the path, as RecordedSourceTest's specification in core: each entry is stored and published, each
    // complete page committed, and the next page read once every entry of a page is published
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
    static Map<String, String> configuration(PinSource source, String connector) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", connector);
        configuration.put("data.collector.worker.threads", "1");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", ORIGIN + "=" + source.url());
        return configuration;
    }

    // the events of one run, and its failure as class names, as the text of its golden file
    static String events(PinSource source, String path) {
        Map<String, String> configuration = configuration(source, "discarding");
        RecordingEngineObserver.start();
        RuntimeException failure = null;
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(pages(path))
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .workerObserver(new WorkerObserver(
                            observable -> RecordingEngineObserver.note("worker observer start"),
                            (observable, status) -> RecordingEngineObserver.note("worker observer finish " + status)))
                    .build();
            try {
                worker.run();
            } catch (RuntimeException e) {
                failure = e;
            }
            awaitResponses();
        } finally {
            RecordingEngineObserver.stop();
        }
        StringBuilder text = new StringBuilder();
        text.append("on the thread that runs the worker:\n");
        RecordingEngineObserver.run().forEach(line -> text.append("  ").append(line).append('\n'));
        text.append("on the other threads (the worker's pool; a line of the HTTP client's threads starts with [client]):\n");
        RecordingEngineObserver.other().forEach(line -> text.append("  ").append(line).append('\n'));
        text.append("requests ended, counted:\n");
        RecordingEngineObserver.responses().stream().sorted().forEach(line -> text.append("  ").append(line).append('\n'));
        text.append("the run's failure, and its causes:\n");
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append("  ").append(cause.getClass().getName()).append('\n');
        }
        return text.toString();
    }

    // the HTTP client reports the end of a request on a thread of its own, which may come after the run returns
    static void awaitResponses() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (requestsStarted() > RecordingEngineObserver.responses().size() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        assertEquals(requestsStarted(), RecordingEngineObserver.responses().size(), "every request has ended");
    }

    static long requestsStarted() {
        return Stream.concat(RecordingEngineObserver.run().stream(), RecordingEngineObserver.other().stream())
                .filter(line -> line.startsWith("request ") || line.startsWith("[client] request "))
                .count();
    }

    @Test
    @Timeout(60)
    void thatARunOfTwoPagesGivesTheseEvents() {
        try (PinSource source = new PinSource()) {
            String events = events(source, "/items");
            assertTrue(events.endsWith("causes:\n"), "the run does not fail");
            StreamSnapshot.assertGolden(events, GOLDEN.resolve("completed.txt"));
        }
    }

    @Test
    @Timeout(60)
    void thatARunWhoseSecondPageIsRefusedGivesTheseEvents() {
        try (PinSource source = new PinSource()) {
            String events = events(source, "/refused/items");
            assertTrue(events.contains("workerFinished EVENTS FAILED"), "the run fails");
            StreamSnapshot.assertGolden(events, GOLDEN.resolve("failed.txt"));
        }
    }
}
