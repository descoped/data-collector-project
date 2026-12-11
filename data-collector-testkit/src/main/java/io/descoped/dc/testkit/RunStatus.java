package io.descoped.dc.testkit;

/**
 * How a run of a case stands, as the worker's observers hear it: the kit's own words for dc's status of a worker, so a
 * test names no class of dc's engine.
 */
public enum RunStatus {

    /**
     * The run has started and not ended.
     */
    RUNNING,

    /**
     * The run ended having done all its work.
     */
    COMPLETED,

    /**
     * The run ended with a failure.
     */
    FAILED,

    /**
     * The run was stopped before it ended, as the server stops a task.
     */
    CANCELED
}
