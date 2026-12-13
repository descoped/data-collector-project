package io.descoped.dc.core.engine;

import io.descoped.dc.core.executor.TerminationException;

import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Whether a run was stopped, and the wait that turns a stop into the run's failure: a task of the run's group waits
 * here, and throws a {@link TerminationException} when the run is stopped, which cancels everything else the run
 * forked. Whichever comes first, the stop or the end of the run's work, decides; the other is then ignored. A stop
 * while a feed runs is a {@link CompletionException} around the {@link TerminationException}, as a feed
 * gives every failure of its pages.
 * <p>
 * The cancel reaches the run's threads one after the other, each by its interrupt, so for a moment after a stop a
 * thread can still go on. What must not happen after a stop does not wait for the interrupt: the run's threads ask
 * here ({@link #check()}) before each step and before each write to the stream, so once {@link #stop()} has returned
 * no step starts and nothing more is written.
 */
public final class RunControl {

    private enum Outcome {STOPPED, STOPPED_IN_A_FEED, ENDED}

    private final AtomicReference<Outcome> outcome = new AtomicReference<>();
    private final CountDownLatch decided = new CountDownLatch(1);
    private final AtomicInteger feeds = new AtomicInteger();

    /**
     * Asks the run to stop. A stop after the run's work ended does nothing.
     */
    public void stop() {
        decide(feeds.get() > 0 ? Outcome.STOPPED_IN_A_FEED : Outcome.STOPPED);
    }

    /**
     * Tells that the run's work ended, so the wait for a stop ends too.
     */
    public void ended() {
        decide(Outcome.ENDED);
    }

    /**
     * Whether a stop came before the end of the run's work.
     *
     * @return whether the run was stopped
     */
    public boolean isStopped() {
        Outcome now = outcome.get();
        return now == Outcome.STOPPED || now == Outcome.STOPPED_IN_A_FEED;
    }

    /**
     * Ends the calling thread's work when the run was stopped. A thread of the run calls it before it starts a step
     * and before it writes to the stream.
     *
     * @throws TerminationException when the run was stopped
     */
    public void check() {
        if (isStopped()) {
            throw new TerminationException();
        }
    }

    /**
     * The failure of a stopped run: a {@link TerminationException}, inside a {@link CompletionException} when the
     * stop came while a feed ran.
     *
     * @return the failure
     */
    public RuntimeException stopped() {
        return outcome.get() == Outcome.STOPPED_IN_A_FEED
                ? new CompletionException(new TerminationException()) : new TerminationException();
    }

    /**
     * A feed starts.
     */
    public void feedStarted() {
        feeds.incrementAndGet();
    }

    /**
     * A feed ended.
     */
    public void feedEnded() {
        feeds.decrementAndGet();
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
     * @throws CompletionException  around the {@link TerminationException}, when the run was stopped while a feed
     *                              ran
     */
    public void awaitStop() {
        try {
            decided.await();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return;
        }
        if (isStopped()) {
            throw stopped();
        }
    }
}
