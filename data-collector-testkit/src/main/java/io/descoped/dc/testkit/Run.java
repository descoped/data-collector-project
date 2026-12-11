package io.descoped.dc.testkit;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerStatus;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A run of a worker on a thread of its own, as {@link SpecificationCase#start(String)} gives it.
 */
public final class Run {

    private static final long RUN_SECONDS = 30;

    private final Worker worker;
    private final Thread thread;
    private final AtomicReference<WorkerStatus> status;
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    private Run(Worker worker, AtomicReference<WorkerStatus> status) {
        this.worker = worker;
        this.status = status;
        this.thread = new Thread(this::run, "specification-case-run");
    }

    // starts a worker whose observer gives its status
    static Run start(Worker worker, AtomicReference<WorkerStatus> status) {
        Run run = new Run(worker, status);
        run.thread.start();
        return run;
    }

    private void run() {
        try {
            worker.run();
        } catch (RuntimeException | Error e) {
            failure.set(e);
        }
    }

    // dc's worker of the run, which dc's own tests reach through CaseEngine
    Worker worker() {
        return worker;
    }

    /**
     * The id of the run's worker, by which an engine observer hears its events.
     *
     * @return the id
     */
    public UUID workerId() {
        return worker.getWorkerId();
    }

    /**
     * The thread of the run, for a test that interrupts it.
     *
     * @return the thread
     */
    public Thread thread() {
        return thread;
    }

    /**
     * Asks the run to stop, as the server stops a task.
     */
    public void stop() {
        worker.terminate();
    }

    /**
     * Whether the run has ended: its observer heard the status.
     *
     * @return whether it has ended
     */
    public boolean hasEnded() {
        return status.get() != null;
    }

    /**
     * Waits, at most 30 seconds, for the run to end, and fails when it does not.
     *
     * @return how it ended
     * @throws InterruptedException when the test is interrupted
     */
    public Ending awaitEnd() throws InterruptedException {
        thread.join(TimeUnit.SECONDS.toMillis(RUN_SECONDS));
        assertFalse(thread.isAlive(), "the run ends");
        WorkerStatus heard = status.get();
        return new Ending(heard == null ? null : RunStatus.valueOf(heard.name()), failure.get());
    }
}
