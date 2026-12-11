package io.descoped.dc.testkit;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A run of a worker on a thread of its own, as {@link SpecificationCase#start(String)} gives it.
 */
public final class Run {

    private static final long RUN_SECONDS = 30;

    private final BuiltWorker worker;
    private final Thread thread;
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    private Run(BuiltWorker worker) {
        this.worker = worker;
        this.thread = new Thread(this::run, "specification-case-run");
    }

    // starts a worker the case built
    static Run start(BuiltWorker worker) {
        Run run = new Run(worker);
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

    // the worker the case built for the run
    BuiltWorker built() {
        return worker;
    }

    /**
     * The id of the run's worker, by which an engine observer hears its events.
     *
     * @return the id
     */
    public UUID workerId() {
        return worker.id();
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
        worker.stop();
    }

    /**
     * Whether the run has ended: its observer heard the status.
     *
     * @return whether it has ended
     */
    public boolean hasEnded() {
        return worker.status() != null;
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
        return new Ending(worker.status(), failure.get());
    }
}
