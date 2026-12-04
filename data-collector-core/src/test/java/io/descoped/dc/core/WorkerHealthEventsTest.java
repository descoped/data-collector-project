package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.health.HealthResourceUtils;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The events of the pinned health run (WorkerHealthPinTest) carry what the health monitor is told: the run's
 * settings, start and end, the requests and their durations, the failed attempts, the prefetch threshold and count,
 * the expected and completed positions, and the first and last positions. The monitor is fed as the engine feeds it
 * today, the events are recorded beside it, and each value the events give equals the monitor's.
 */
@ExtendWith(TestServerExtension.class)
class WorkerHealthEventsTest {

    @Inject
    TestServer testServer;

    // what the recorded events add up to, as the monitor counts it
    static final class Totals implements EngineObserver {
        RunEvent run;
        String status;
        Instant ended;
        long requests;
        long requestMillis;
        long lastRequestMillis;
        long failedAttempts;
        int prefetchThreshold;
        long prefetchCount;
        long expected;
        long completed;
        String startPosition;
        String lastPosition;

        @Override
        public void runStarted(RunEvent event) {
            run = event;
        }

        @Override
        public void runEnded(WorkerEvent worker, String outcome, Instant end, Throwable failure) {
            status = outcome;
            ended = end;
        }

        @Override
        public void attemptFailed(NodeEvent operation, int attempt) {
            failedAttempts++;
        }

        @Override
        public void requestCompleted(NodeEvent operation, Duration duration) {
            requests++;
            requestMillis += duration.toMillis();
            lastRequestMillis = duration.toMillis();
        }

        @Override
        public void paginateStarted(NodeEvent paginate, int threshold) {
            prefetchThreshold = threshold;
        }

        @Override
        public void pageStarted(NodeEvent paginate) {
            prefetchCount++;
        }

        @Override
        public void pageEntriesCompleted(NodeEvent paginate) {
            prefetchCount--;
        }

        @Override
        public void positionsExpected(NodeEvent paginate, int count) {
            expected += count;
        }

        @Override
        public void positionsCompleted(NodeEvent paginate, int count) {
            completed += count;
        }

        @Override
        public void positionsReleased(PositionEvent first, PositionEvent last) {
            if (startPosition == null) {
                startPosition = first.position();
            }
            lastPosition = last.position();
        }

        @Override
        public void positionRead(PositionEvent position) {
            lastPosition = position.position();
        }
    }

    @Test
    @Timeout(60)
    void thatTheEventsOfThePinnedRunCarryWhatTheMonitorIsTold() throws Exception {
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.example.test", RecordedSourceTest.RECORDING));
        AtomicReference<HealthWorkerResource> health = new AtomicReference<>();
        WorkerEventsRecorder recorder = new WorkerEventsRecorder();
        EngineObservers.instance().add(recorder);
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(RecordedSourceTest.specification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .workerObserver(new WorkerObserver(observable -> {
                        recorder.workerId(observable.workerId());
                        health.set(new HealthWorkerResource(observable.workerId()));
                        observable.context().services().register(HealthWorkerMonitor.class, health.get().getMonitor());
                    }, (observable, status) -> {
                    }))
                    .build()
                    .run();
        } finally {
            EngineObservers.instance().remove(recorder);
        }

        assertNotNull(health.get(), "the start observer registered the monitor");
        Totals totals = new Totals();
        recorder.replay(totals);
        HealthWorkerMonitor.WorkerInfo info = health.get().getMonitor().build();

        assertNotNull(totals.run, "the run started");
        assertEquals(info.specificationId, totals.run.worker().specificationId());
        assertEquals(info.name, totals.run.worker().name());
        assertEquals(info.startFunction, "io.descoped.dc.api.node." + totals.run.start().type());
        assertEquals(info.startFunctionId, totals.run.start().id());
        assertEquals(info.started, Instant.ofEpochMilli(totals.run.started().toEpochMilli()).toString());
        assertEquals(info.contentStoreInfo.topic, totals.run.topic());
        assertEquals(info.securityInfo.sslBundleName, totals.run.settings().sslBundleName());
        assertEquals(info.requestInfo.httpClientTimeoutSeconds, totals.run.settings().clientTimeoutSeconds());
        assertEquals(info.requestInfo.httpRequestTimeoutSeconds, totals.run.settings().requestTimeoutSeconds());
        assertEquals(info.requestInfo.requestHeaders, totals.run.settings().headers());
        Map<String, Object> pool = new LinkedHashMap<>();
        pool.put("core-pool-size", totals.run.settings().corePoolSize());
        pool.put("maximum-pool-size", totals.run.settings().maximumPoolSize());
        assertEquals(info.threadPoolInfo, pool);

        assertEquals(info.status.name(), totals.status);
        assertEquals(info.ended, Instant.ofEpochMilli(totals.ended.toEpochMilli()).toString());

        assertEquals(info.requestInfo.requestCount, totals.requests);
        assertTrue(totals.requests > 0, "the run sent requests");
        assertEquals(info.requestInfo.lastRequestDurationMillis, totals.lastRequestMillis);
        assertEquals(info.requestInfo.averageRequestDurationMillis, Math.round(HealthResourceUtils.divide(totals.requestMillis, totals.requests)));
        assertEquals(info.requestInfo.retryOnFailureCount, totals.failedAttempts);
        assertEquals(info.requestInfo.prefetchThreshold, totals.prefetchThreshold);
        assertEquals(info.requestInfo.prefetchCount, totals.prefetchCount);
        assertEquals(info.requestInfo.expectedCount, totals.expected);
        assertEquals(info.requestInfo.completedCount, totals.completed);

        assertEquals(info.contentStoreInfo.startPosition, totals.startPosition);
        assertEquals(info.contentStoreInfo.lastPosition, totals.lastPosition);
    }
}
