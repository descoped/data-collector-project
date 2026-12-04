package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The Prometheus metrics of a run, as /metrics shows them (L12, L13, L14 of the engine inventory): the metrics of the
 * worker, of requests, of the content stream, of pages and of entries, with their labels. Each test is the text of a
 * specification (EngineCase) against a source it scripts, and compares each metric before and after one run: the
 * metrics are the JVM's, so this holds while test classes run one after another. The events of requests that fail
 * are heard by an observer the case listens with.
 *
 * The metrics of nodes (dc_node_duration and dc_node_failure, labelled with a node type of today's engine) go with
 * today's engine: OldEngineEventsPinsTest pins them.
 */
@ExtendWith(TestServerExtension.class)
class EngineObserverMetricsTest {

    static final String LOCATION = "location";
    static final String TOPIC = "topic";
    static final String SOURCE = EngineCase.ORIGIN;
    static final String STARTED = "dc_client_request_started_total";
    static final String FAILURES = "dc_client_request_failure_total";
    static final String RETRIES = "dc_client_request_retry_total";
    static final String SPECIFICATION = "specification";
    static final String ATTEMPT_FAILED = "attemptFailed ";
    static final String DOES_NOT_EXIST = "GET /does-not-exist";

    @Inject
    TestServer testServer;

    // a metric's name and labels, read before and after a run
    record Sample(String name, String[] labelNames, String[] labelValues) {

        static Sample of(String name, String... labels) {
            String[] names = new String[labels.length / 2];
            String[] values = new String[labels.length / 2];
            for (int i = 0; i < names.length; i++) {
                names[i] = labels[2 * i];
                values[i] = labels[2 * i + 1];
            }
            return new Sample(name, names, values);
        }

        double value() {
            return MetricSamples.value(name, labelNames, labelValues);
        }

        @Override
        public String toString() {
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < labelNames.length; i++) {
                labels.add(labelNames[i] + "=" + labelValues[i]);
            }
            return name + labels;
        }
    }

    // what each sample rose by while a run ran
    static Map<String, Double> rise(List<Sample> samples, RunCall run) throws Exception {
        Map<Sample, Double> before = new LinkedHashMap<>();
        samples.forEach(sample -> before.put(sample, sample.value()));
        run.run();
        Map<String, Double> rise = new LinkedHashMap<>();
        samples.forEach(sample -> rise.put(sample.toString(), sample.value() - before.get(sample)));
        return rise;
    }

    @FunctionalInterface
    interface RunCall {
        void run() throws Exception;
    }

    // L14: three pages of ten entries; the page topic keeps the two complete pages before the empty one is read
    @Test
    @Timeout(60)
    void thatAPaginatedRunIsCounted() throws Exception {
        String specification = "observer-paginate";
        String topic = "observer-topic";
        List<Sample> samples = List.of(
                Sample.of("dc_worker_started_total", SPECIFICATION, specification),
                Sample.of("dc_worker_finished_total", SPECIFICATION, specification, "status", "COMPLETED"),
                Sample.of(STARTED, LOCATION, SOURCE),
                Sample.of("dc_client_request_completed_total", LOCATION, SOURCE, "statusCode", "200", "emptyResponse", "false"),
                Sample.of("dc_client_request_duration_count", LOCATION, SOURCE),
                Sample.of(FAILURES, LOCATION, SOURCE),
                Sample.of(RETRIES, LOCATION, SOURCE),
                Sample.of("dc_pagination_page_total", "node", "page-loop"),
                Sample.of("dc_parallel_entry_total"),
                Sample.of("dc_content_stream_buffer_pagination_entry_count_total", TOPIC, topic),
                Sample.of("dc_content_stream_buffer_entry_document_count_total", TOPIC, topic),
                Sample.of("dc_content_stream_pagination_entry_publish_position_count_total", TOPIC, topic),
                Sample.of("dc_content_stream_pagination_page_publish_count_total", TOPIC, topic),
                Sample.of("dc_content_stream_pagination_page_publish_duration_count", TOPIC, topic));

        Sample publishes = Sample.of("dc_content_stream_pagination_entry_publish_position_duration_count", TOPIC, topic);
        double publishesBefore = publishes.value();
        Map<String, Double> rise;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(WorkerHealthEventsTest::events);
            rise = rise(samples, () -> assertEquals(Status.COMPLETED, engineCase.run("""
                    specification observer-paginate "paginate" {
                      topic "observer-topic"
                      var nextPosition = "1"

                      paginate page-loop {
                        cursor fromPosition = nextPosition
                        until nextPosition is null
                        read-ahead 5
                        keep-pages
                        call page()
                      }

                      get page "https://source.test/observer/events?position=${fromPosition}&pageSize=10&stopAt=30" {
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next nextPosition = jq '.next'
                      }
                    }
                    """).status()));
            assertEquals(30, engineCase.positions(topic).size());
        }

        Map<String, Double> expected = new LinkedHashMap<>();
        List<Double> rises = List.of(1d, 1d, 3d, 3d, 3d, 0d, 0d, 3d, 30d, 30d, 0d, 30d, 3d, 3d);
        for (int i = 0; i < samples.size(); i++) {
            expected.put(samples.get(i).toString(), rises.get(i));
        }
        assertEquals(expected, rise, MetricSamples::text);
        // one publish may release several positions at once, as the pool's threads finish their entries: a publish
        // is timed once, its positions counted each
        double timedPublishes = publishes.value() - publishesBefore;
        assertTrue(timedPublishes >= 1 && timedPublishes <= 30, () -> "publishes timed: " + timedPublishes);
    }

    // an observer of the events of requests that fail: each as its name and its fields
    static final class FailedRequests implements EngineObserver {

        final List<String> events = new CopyOnWriteArrayList<>();

        @Override
        public void attemptFailed(NodeEvent operation, int attempt) {
            events.add(ATTEMPT_FAILED + operation.type() + " " + operation.id() + " " + attempt);
        }

        @Override
        public void requestRetried(RequestEvent request, int attempt) {
            events.add("requestRetried " + request.location() + " " + attempt);
        }

        @Override
        public void operationFailed(RequestEvent request, Throwable failure) {
            events.add("operationFailed " + request.location() + ": " + failure.getClass().getSimpleName());
        }
    }

    // a request of a given method that is refused (404) on each of its three attempts, the only step of the run
    List<Object> refused(String method, String specification) throws Exception {
        List<Sample> samples = List.of(
                Sample.of("dc_worker_finished_total", SPECIFICATION, specification, "status", "FAILED"),
                Sample.of(STARTED, LOCATION, SOURCE),
                Sample.of("dc_client_request_completed_total", LOCATION, SOURCE, "statusCode", "404", "emptyResponse", "false"),
                Sample.of(RETRIES, LOCATION, SOURCE),
                Sample.of(FAILURES, LOCATION, SOURCE));
        FailedRequests failed = new FailedRequests();
        List<String> lines;
        Map<String, Double> rise;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure("data.collector.http.request.retryCount", "3");
            engineCase.listen(failed);
            engineCase.source().script(request -> Answer.json(404, EngineEdgePinsTest.NOT_FOUND));
            rise = rise(samples, () -> {
                Ending ending = engineCase.run("""
                        specification %s "failure" {
                          topic "observer-failure"

                          %s page "https://source.test/does-not-exist" {
                          }
                        }
                        """.formatted(specification, method));
                assertEquals(Status.FAILED, ending.status(), ending.causes()::toString);
            });
            lines = engineCase.source().lines();
        }
        return List.of(lines, rise, failed.events);
    }

    // L12, L13, L14: three attempts of a GET fail. Each is counted as started and answered 404; each fails
    // (attemptFailed), the first two are tried again (requestRetried, dc_client_request_retry); the step then fails,
    // which only a GET reports (operationFailed, dc_client_request_failure)
    @Test
    @Timeout(60)
    void thatAFailedGetIsCounted() throws Exception {
        List<Object> refused = refused("get", "observer-failure");

        assertEquals(List.of(DOES_NOT_EXIST, DOES_NOT_EXIST, DOES_NOT_EXIST), refused.get(0));
        assertEquals(List.of(1d, 3d, 3d, 2d, 1d), List.copyOf(((Map<?, ?>) refused.get(1)).values()), refused.get(1)::toString);
        assertEquals(List.of(ATTEMPT_FAILED + "Get page 1", "requestRetried https://source.test 1",
                ATTEMPT_FAILED + "Get page 2", "requestRetried https://source.test 2",
                ATTEMPT_FAILED + "Get page 3", "operationFailed https://source.test: IllegalStateException"), refused.get(2));
    }

    // L12, X19: a POST, a PUT or a DELETE that fails in the same way is not reported as a failed step: no
    // operationFailed, and dc_client_request_failure does not rise; its attempts and retries are as a GET's
    @ParameterizedTest
    @ValueSource(strings = {"post", "put", "delete"})
    @Tag("odd")
    @Timeout(60)
    void thatAFailedPostPutOrDeleteIsNotCountedAsAFailedStep(String method) throws Exception {
        List<Object> refused = refused(method, "observer-failure-" + method);
        String type = Character.toUpperCase(method.charAt(0)) + method.substring(1);
        String line = method.toUpperCase() + " /does-not-exist";

        assertEquals(List.of(line, line, line), refused.get(0));
        assertEquals(List.of(1d, 3d, 3d, 2d, 0d), List.copyOf(((Map<?, ?>) refused.get(1)).values()), refused.get(1)::toString);
        assertEquals(List.of(ATTEMPT_FAILED + type + " page 1", "requestRetried https://source.test 1",
                ATTEMPT_FAILED + type + " page 2", "requestRetried https://source.test 2",
                ATTEMPT_FAILED + type + " page 3"), refused.get(2));
    }

    // L14: a refused publish is counted: one worker thread buffers and publishes the entries one after the other; the
    // publish of 2, which the store refuses, is counted and timed as the publish of 1 before it is, and 3 is never
    // published
    @Test
    @Timeout(60)
    void thatARefusedPublishIsCounted() throws Exception {
        String topic = "observer-refused";
        List<Sample> samples = List.of(
                Sample.of("dc_worker_finished_total", SPECIFICATION, topic, "status", "FAILED"),
                Sample.of("dc_content_stream_buffer_pagination_entry_count_total", TOPIC, topic),
                Sample.of("dc_content_stream_pagination_entry_publish_position_count_total", TOPIC, topic),
                Sample.of("dc_content_stream_pagination_entry_publish_position_duration_count", TOPIC, topic));
        Map<String, Double> rise;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            // one thread, so that the entries are buffered and published one after the other and the counts are fixed
            engineCase.settings().configure("data.collector.worker.threads", "1");
            engineCase.source().script(request -> Answer.json("""
                    {"items": [{"id": "1"}, {"id": "2"}, {"id": "3"}]}"""));
            ContentStore refusing = RefusingContentStore.refusingFrom(engineCase.store(), topic, "2");
            rise = rise(samples, () -> assertEquals(Status.FAILED, engineCase.run("""
                    specification observer-refused "refused" {
                      topic "observer-refused"

                      get list "https://source.test/items" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """, refusing).status()));
            assertEquals(List.of("1"), engineCase.positions(topic));
        }
        assertEquals(List.of(1d, 2d, 2d, 2d), List.copyOf(rise.values()), rise::toString);
    }
}
