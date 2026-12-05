package io.descoped.dc.core.util;

import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Long work on a thread of its own: the run of a worker, an integrity check, a recovery, an export that follows a
 * topic. Such work is never given to the JVM's common pool
 * ({@code CompletableFuture.supplyAsync} without an executor), which has one thread on a machine with one or two
 * processors: work that runs for long, or waits, on that thread keeps everything else queued on the pool from ever
 * starting.
 */
public final class OwnThread {

    private OwnThread() {
    }

    /**
     * An executor that starts a thread for each task it is given: a daemon thread, as the threads of the common pool
     * are, so the work does not keep the JVM alive.
     *
     * @param name the name of each thread, such as {@code dc-integrity-check-<topic>}; it is seen in thread dumps and
     *             logs, so it holds nothing secret
     * @return the executor
     */
    public static Executor named(String name) {
        Objects.requireNonNull(name);
        return task -> Thread.ofPlatform().name(name).daemon(true).start(task);
    }
}
