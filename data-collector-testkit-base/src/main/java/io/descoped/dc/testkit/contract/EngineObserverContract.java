package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * What every engine observer does, as tests: a provider's test class extends it, says how its observer is made, and
 * passes. The engine calls an observer synchronously, on the thread that does the work, and catches what it throws, so
 * an observer that throws never stops a run nor changes its stream (dc's own tests hold that: core's
 * {@code ThrowingObserverTest}); but the event is lost to it, and the engine logs a warning. So dc relies on an
 * observer in this way:
 * <ul>
 *     <li><b>No exception reaches the engine.</b> It hears every event of a run in the engine's order, of a run that
 *     completed, failed or was cancelled, and of a run that never started, without throwing, and gives back an
 *     observation (never {@code null}) for each request and each write of the content store, which the engine fails
 *     and closes.</li>
 *     <li><b>Events it did not expect.</b> An observer is added while workers run, and hears every worker of the JVM:
 *     the events of a worker it never heard start, of another worker, and with what the engine leaves empty (a
 *     position, a location, the latencies of a window, a failure) are heard as well.</li>
 *     <li><b>Many threads at once.</b> The items of a run send their events on many threads at once.</li>
 *     <li><b>It does not block.</b> Each test of a run's events ends well within its time.</li>
 * </ul>
 */
public abstract class EngineObserverContract {

    private static final int THREADS = 8;
    private static final int EVENTS = 200;

    /**
     * Creates the contract's tests.
     */
    protected EngineObserverContract() {
        // the subclass says how the observer is made
    }

    /**
     * Makes the observer, as dc makes it for a worker or finds it with the service loader.
     *
     * @param workerId the id of the worker whose events the observer hears, where it is made for one worker
     * @return the observer
     */
    protected abstract EngineObserver observer(UUID workerId);

    /**
     * The events of one run, as the engine tells them.
     *
     * @param worker the worker
     * @param topic  its topic
     */
    private record Run(WorkerEvent worker, String topic) {

        static Run of(UUID workerId) {
            return new Run(new WorkerEvent(workerId, "contract-specification", "contract"), "contract-topic");
        }

        FunctionEvent feed() {
            return new FunctionEvent(worker.workerId(), "Feed", "page-loop");
        }

        FunctionEvent get() {
            return new FunctionEvent(worker.workerId(), "Get", "item");
        }

        HostEvent host() {
            return new HostEvent(worker.workerId(), "source.example");
        }

        RunEvent started(String sslBundleName) {
            return new RunEvent(worker, Instant.now(), feed(), topic, new RunEvent.Settings(Duration.ofSeconds(20), Duration.ofSeconds(15),
                    Map.of("Accept", List.of("application/json"), "Authorization", List.of("****")), sslBundleName,
                    4, 4));
        }
    }

    private static void start(EngineObserver observer, Run run, String sslBundleName) {
        observer.workerStarted(run.worker());
        observer.runStarted(run.started(sslBundleName));
        observer.feedStarted(run.feed(), 4);
        observer.pageStarted(run.feed());
    }

    // a request of a run, answered or failed, and tried again
    private static void request(EngineObserver observer, Run run, String location, int attempt, boolean answered) {
        RequestEvent event = new RequestEvent(location);
        RequestObservation observation = observer.requestStarted(event);
        assertNotNull(observation, "the observation of a request");
        if (answered) {
            observation.responded(200, false);
        } else {
            observation.failed(new IllegalStateException("No response received"));
            observer.attemptFailed(run.get(), attempt);
            observer.requestRetried(event, attempt);
            observer.operationFailed(event, new IllegalStateException("the step failed"));
        }
        observation.close();
        observer.requestCompleted(run.get(), Duration.ofMillis(12));
    }

    // what the content store is told of a page and its entries
    private static void content(EngineObserver observer, Run run, String position, boolean fails) {
        ContentEvent event = new ContentEvent(run.topic(), 1);
        observer.entryFannedOut(run.get());
        observer.entryBuffered(event);
        observer.documentBuffered(event);
        Observation page = observer.addingPage(event);
        assertNotNull(page, "the observation of adding a page");
        Observation publishing = observer.publishing(event, 1);
        assertNotNull(publishing, "the observation of publishing");
        if (fails) {
            page.failed(new IllegalStateException("the store refused"));
            publishing.failed(new IllegalStateException("the store refused"));
        }
        page.close();
        publishing.close();
        observer.positionsReleased(new PositionEvent(run.worker().workerId(), run.topic(), position),
                new PositionEvent(run.worker().workerId(), run.topic(), position));
    }

    // what the host limiter tells of a host
    private static void host(EngineObserver observer, Run run, boolean measured) {
        observer.limitChanged(run.host(), 4, 2, "the host answered 429");
        observer.limitWindowEnded(run.host(), new LimitWindow(4, 5, 4, 3, measured ? Duration.ofMillis(40) : null,
                measured ? Duration.ofMillis(90) : null, measured ? Duration.ofMillis(35) : null,
                LimitWindow.Latency.NORMAL, !measured, Duration.ofSeconds(2), Duration.ofMillis(10)));
        observer.hostPaused(run.host(), Instant.now().plusSeconds(1), "Retry-After");
        observer.hostBlocked(run.host(), "the host answered 403", false);
        observer.retryRefused(run.host());
        observer.hostBudgetWaited(run.host(), Duration.ofSeconds(1), "its budget per 1h");
        observer.hostBudgetEnded(run.host(), "its budget per 1h");
    }

    private static void end(EngineObserver observer, Run run, String status, Throwable failure) {
        observer.pageCompleted(run.feed());
        observer.positionsExpected(run.feed(), 2);
        observer.positionsCompleted(run.feed(), 2);
        observer.pageEntriesCompleted(run.feed());
        observer.runEnded(run.worker(), status, Instant.now(), failure);
        observer.workerFinished(run.worker(), status);
    }

    /**
     * The events of a run that completed, in the engine's order, reach the observer without an exception, and it
     * gives an observation of each request and each write.
     */
    @Test
    @Timeout(30)
    public void thatARunInTheEnginesOrderIsHeard() {
        UUID workerId = UUID.randomUUID();
        EngineObserver observer = observer(workerId);
        Run run = Run.of(workerId);
        start(observer, run, "contract-bundle");
        request(observer, run, "https://source.example", 1, false);
        request(observer, run, "https://source.example", 2, true);
        content(observer, run, "1", false);
        content(observer, run, "2", false);
        host(observer, run, true);
        end(observer, run, "COMPLETED", null);
    }

    /**
     * The events of a run that failed, of one that was cancelled, and of one that never started because a worker
     * observer's start threw, reach the observer without an exception.
     */
    @Test
    @Timeout(30)
    public void thatAFailedACancelledAndAnUnstartedRunAreHeard() {
        UUID failedId = UUID.randomUUID();
        EngineObserver failed = observer(failedId);
        Run run = Run.of(failedId);
        start(failed, run, null);
        request(failed, run, "https://source.example", 1, false);
        content(failed, run, "1", true);
        end(failed, run, "FAILED", new IllegalStateException("No response received"));

        UUID cancelledId = UUID.randomUUID();
        EngineObserver cancelled = observer(cancelledId);
        Run stopped = Run.of(cancelledId);
        start(cancelled, stopped, null);
        end(cancelled, stopped, "CANCELED", new CancellationException("the run was stopped"));

        UUID unstartedId = UUID.randomUUID();
        EngineObserver unstarted = observer(unstartedId);
        Run never = Run.of(unstartedId);
        unstarted.workerStarted(never.worker());
        unstarted.runEnded(never.worker(), "FAILED", Instant.now(), new IllegalStateException("an observer failed"));
        unstarted.workerFinished(never.worker(), "FAILED");
    }

    /**
     * The events of a worker the observer never heard start, of another worker, and with what the engine leaves
     * empty, reach the observer without an exception.
     */
    @Test
    @Timeout(30)
    public void thatEventsItDidNotExpectAreHeard() {
        UUID workerId = UUID.randomUUID();
        EngineObserver observer = observer(workerId);
        Run own = Run.of(workerId);
        Run other = Run.of(UUID.randomUUID());
        // a worker it never heard start: it was added while the run ran
        request(observer, own, "https://source.example", 1, true);
        content(observer, own, "1", false);
        end(observer, own, "COMPLETED", null);
        // another worker of the JVM, with what the engine leaves empty
        start(observer, other, null);
        request(observer, other, "", 1, false);
        content(observer, other, null, false);
        host(observer, other, false);
        end(observer, other, "COMPLETED", null);
    }

    /**
     * The events of the items of a run, sent on many threads at once, reach the observer without an exception.
     *
     * @throws Exception when a thread cannot be waited for
     */
    @Test
    @Timeout(60)
    public void thatEventsFromManyThreadsAreHeard() throws Exception {
        UUID workerId = UUID.randomUUID();
        EngineObserver observer = observer(workerId);
        Run run = Run.of(workerId);
        start(observer, run, null);
        Concurrently.run(THREADS, thread -> {
            for (int event = 0; event < EVENTS; event++) {
                request(observer, run, "https://source.example", 1 + event % 3, event % 5 != 0);
                content(observer, run, thread + "-" + event, event % 7 == 0);
                if (event % 20 == 0) {
                    host(observer, run, event % 40 == 0);
                }
            }
        });
        end(observer, run, "COMPLETED", null);
    }
}
