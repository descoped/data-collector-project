package io.descoped.dc.core.engine;

import io.descoped.dc.api.TerminationException;

import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Whether a run was stopped, and the wait that turns a stop into the run's failure: a task of the run's group waits
 * here, and throws a {@link TerminationException} when the run is stopped, which cancels everything else the run
 * forked. Whichever comes first, the stop or the end of the run's work, decides; the other is then ignored. A stop
 * while a paginate runs is a {@link CompletionException} around the {@link TerminationException}, as a paginate
 * gives every failure of its pages.
 */
final class RunControl {

    private enum Outcome {STOPPED, ENDED}

    private final AtomicReference<Outcome> outcome = new AtomicReference<>();
    private final CountDownLatch decided = new CountDownLatch(1);
    private final AtomicInteger paginates = new AtomicInteger();

    /**
     * Asks the run to stop. A stop after the run's work ended does nothing.
     */
    void stop() {
        decide(Outcome.STOPPED);
    }

    /**
     * Tells that the run's work ended, so the wait for a stop ends too.
     */
    void ended() {
        decide(Outcome.ENDED);
    }

    /**
     * Whether a stop came before the end of the run's work.
     *
     * @return whether the run was stopped
     */
    boolean isStopped() {
        return outcome.get() == Outcome.STOPPED;
    }

    /**
     * A paginate starts.
     */
    void paginateStarted() {
        paginates.incrementAndGet();
    }

    /**
     * A paginate ended.
     */
    void paginateEnded() {
        paginates.decrementAndGet();
    }

    private void decide(Outcome first) {
        if (outcome.compareAndSet(null, first)) {
            decided.countDown();
        }
    }

    /**
     * Waits for a stop or for the end of the run's work. An interrupt ends the wait quietly: it comes when the run's
     * group is cancelled for another reason.
     *
     * @throws TerminationException when the run was stopped
     * @throws CompletionException  around the {@link TerminationException}, when the run was stopped while a paginate
     *                              ran
     */
    void awaitStop() {
        try {
            decided.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (isStopped()) {
            throw paginates.get() > 0 ? new CompletionException(new TerminationException()) : new TerminationException();
        }
    }
}
