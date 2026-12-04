package io.descoped.dc.core.engine;

import io.descoped.dc.api.TerminationException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Whether a run was stopped, and the wait that turns a stop into the run's failure: a task of the run's group waits
 * here, and throws a {@link TerminationException} when the run is stopped, which cancels everything else the run
 * forked. Whichever comes first, the stop or the end of the run's work, decides; the other is then ignored.
 */
final class RunControl {

    private enum Outcome {STOPPED, ENDED}

    private final AtomicReference<Outcome> outcome = new AtomicReference<>();
    private final CountDownLatch decided = new CountDownLatch(1);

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
     */
    void awaitStop() {
        try {
            decided.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (isStopped()) {
            throw new TerminationException();
        }
    }
}
