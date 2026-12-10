package io.descoped.dc.testkit;

import io.descoped.dc.core.executor.TerminationException;
import io.descoped.dc.core.executor.WorkerStatus;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How a run ended.
 *
 * @param status  the status the worker's observers heard
 * @param failure what the run threw, or {@code null}
 */
public record Ending(WorkerStatus status, Throwable failure) {

    /**
     * The failure and its causes, outermost first, each as its class's simple name and its message.
     *
     * @return the chain, empty when the run threw nothing
     */
    public List<String> causes() {
        List<String> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            chain.add(cause.getClass().getSimpleName() + ": " + cause.getMessage());
        }
        return chain;
    }

    /**
     * The failure and its causes, outermost first, each as its class's simple name only.
     *
     * @return the classes
     */
    public List<String> kinds() {
        List<String> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            chain.add(cause.getClass().getSimpleName());
        }
        return chain;
    }

    /**
     * Whether the run was stopped: the failure, or one of its causes, is a {@link TerminationException}.
     *
     * @return whether it was stopped
     */
    public boolean isStopped() {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TerminationException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the run completed, so a test need not name dc's status of a worker.
     *
     * @return whether it completed
     */
    public boolean isCompleted() {
        return status == WorkerStatus.COMPLETED;
    }

    /**
     * Whether the run failed, as {@link #assertFailed} asserts without the message.
     *
     * @return whether it failed
     */
    public boolean isFailed() {
        return status == WorkerStatus.FAILED;
    }

    /**
     * Asserts that the run completed; a failure shows its causes.
     *
     * @return this ending
     */
    public Ending assertCompleted() {
        assertEquals(WorkerStatus.COMPLETED, status, () -> "the run completes: " + causes());
        return this;
    }

    /**
     * Asserts that the run failed, and that the message of the failure or of one of its causes holds a text, such as
     * the code of a failure of dc's ({@code response.too-large}).
     *
     * @param inMessage the text
     * @return this ending
     */
    public Ending assertFailed(String inMessage) {
        assertEquals(WorkerStatus.FAILED, status, () -> "the run fails: " + causes());
        assertTrue(causes().stream().anyMatch(cause -> cause.contains(inMessage)),
                () -> "a message of the failure holds " + inMessage + ": " + causes());
        return this;
    }
}
