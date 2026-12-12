package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Hold;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The health of a run, as the server's /health shows it, from a run of a text (EngineCase): the worker's health monitor
 * hears the run's events by the worker's id and ends with the run's status, for a run of one request, a feed, and
 * a failed run started with runAsync, as the server starts it (from WorkerTest); and a request whose thread is
 * interrupted is not retried.
 */
@ExtendWith(TestServerExtension.class)
class RunHealthPinsTest {

    static final String EMPTY = "{}";

    @Inject
    TestServer testServer;

    // the monitors a test listens with, removed after it
    private final List<HealthWorkerMonitor> monitors = new CopyOnWriteArrayList<>();

    @AfterEach
    void removeTheMonitors() {
        monitors.forEach(EngineObservers.instance()::remove);
        Thread.interrupted();
    }

    // starts a run, its health monitor listening before it starts
    Run startWithHealth(EngineCase engineCase, String text, AtomicReference<HealthWorkerMonitor> monitor) {
        return engineCase.start(text, workerId -> {
            HealthWorkerMonitor health = new HealthWorkerResource(workerId, null).getMonitor();
            monitors.add(health);
            EngineObservers.instance().add(health);
            monitor.set(health);
        });
    }

    @Test
    @Timeout(120)
    void thatARunUpdatesTheHealthMonitor() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(EMPTY));
            AtomicReference<HealthWorkerMonitor> monitor = new AtomicReference<>();

            Ending ending = startWithHealth(engineCase, """
                    specification test "page" {
                      uses api 1
                      topic "topic"

                      get page "https://source.test/events?position=1&pageSize=1" {
                        accept 200..299
                      }
                    }
                    """, monitor).awaitEnd();

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals("COMPLETED", monitor.get().status().name());
            assertEquals(1L, monitor.get().build().requestInfo.requestCount);
        }
    }

    // a feed whose page has no next: it ends after that page
    @Test
    @Timeout(120)
    void thatAFeedUpdatesTheHealthMonitor() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(EMPTY));
            AtomicReference<HealthWorkerMonitor> monitor = new AtomicReference<>();

            Ending ending = startWithHealth(engineCase, """
                    specification test "loop" {
                      uses api 1, jq 1
                      topic "topic"
                      parameter first = "1"

                      feed loop "https://source.test/events?position=${position}&pageSize=1" {
                        accept 200..299
                        start position = "${first}"
                        next position = jq '.next'
                      }
                    }
                    """, monitor).awaitEnd();

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals("COMPLETED", monitor.get().status().name());
            assertEquals(List.of("GET /events?position=1&pageSize=1"), engineCase.source().lines());
        }
    }

    // runAsync, as the server's work manager starts a run, passes the failure on in its future: the event feed has no
    // /api/does-not-exist and answers 404
    @Test
    @Timeout(120)
    void thatRunAsyncPassesTheFailureOn() {
        try (SourceHost feed = EventFeed.serve()) {
            runAsyncPassesTheFailureOn(EventFeed.url(feed, "/api/does-not-exist"));
        }
    }

    private void runAsyncPassesTheFailureOn(String url) {
        Worker worker = Worker.newBuilder()
                .specification(EngineCase.read("""
                        specification test "page" {
                          uses api 1, jq 1, xpath 1, regex 1
                          topic "topic"

                          get page "%s" {
                            accept 200..299
                          }
                        }
                        """.formatted(url)))
                .configuration(Map.of("data.collector.http.request.napOnRetryInMillis", "0"))
                .build();
        HealthWorkerMonitor monitor = new HealthWorkerResource(worker.getWorkerId(), null).getMonitor();
        monitors.add(monitor);
        EngineObservers.instance().add(monitor);

        CompletableFuture<?> future = worker.runAsync();

        CompletableFuture<?> bounded = future.orTimeout(60, TimeUnit.SECONDS);
        CompletionException failure = assertThrows(CompletionException.class, bounded::join);
        assertTrue(String.valueOf(failure.getCause()).contains("No response received"), String.valueOf(failure.getCause()));
        assertEquals("FAILED", monitor.status().name());
        assertEquals(3L, monitor.build().requestInfo.retryOnFailureCount, "each of the three attempts failed");
    }

    // the run's thread is interrupted while its request is in flight: the attempt fails and is not tried again, though
    // three tries are allowed; the run fails (D3)
    @Test
    @Timeout(120)
    void thatAnInterruptedRequestIsNotRetried() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(EMPTY));
            engineCase.settings().configure("data.collector.http.request.retryCount", "3");
            Hold hold = engineCase.source().hold("GET", "/page");
            AtomicReference<HealthWorkerMonitor> monitor = new AtomicReference<>();
            Run run = startWithHealth(engineCase, """
                    specification test "page" {
                      uses api 1
                      topic "topic"

                      get page "https://source.test/page" {
                      }
                    }
                    """, monitor);
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the request is in flight");

            run.thread().interrupt();
            Ending ending = run.awaitEnd();
            hold.release();

            assertEquals(RunStatus.FAILED, ending.status());
            assertEquals(List.of("GET /page"), engineCase.source().lines(), "one attempt only");
            assertEquals(0L, monitor.get().build().requestInfo.retryOnFailureCount);
        }
    }
}
