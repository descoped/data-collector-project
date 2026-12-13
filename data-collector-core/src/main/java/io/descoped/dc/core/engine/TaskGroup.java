package io.descoped.dc.core.engine;

/**
 * The tasks one owner thread forks, each on a virtual thread of its own, in one
 * {@link java.util.concurrent.StructuredTaskScope}. It is the only class of the engine that names the scope (by its
 * full name: an import of a preview API cannot carry {@code @SuppressWarnings}), so that a change of that API touches
 * it alone.
 * <p>
 * Only the thread that opened a group forks into it and joins it. Closing the group cancels what still runs (each
 * such thread is interrupted) and waits until every task has ended, so nothing of a group outlives it.
 */
public final class TaskGroup implements AutoCloseable {

    // the failure of a task, carried through the scope's join: the scope's joiner gives its owner one exception type
    private static final class Failed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Failed(Throwable cause) {
            super(null, cause, false, false);
        }
    }

    @SuppressWarnings("preview")
    private final java.util.concurrent.StructuredTaskScope<Object, ?, RuntimeException> scope;
    // bound for a moment only, to settle the thread's scoped value bindings, see settle()
    private static final ScopedValue<Boolean> SETTLING = ScopedValue.newInstance();
    private boolean joining;

    @SuppressWarnings("preview")
    private TaskGroup(java.util.concurrent.StructuredTaskScope<Object, ?, RuntimeException> scope) {
        this.scope = scope;
    }

    /**
     * A group whose first failed task cancels the others; {@link #join()} then throws that failure.
     *
     * @return the group, owned by the calling thread
     */
    @SuppressWarnings("preview")
    public static TaskGroup failFast() {
        settle();
        return new TaskGroup(java.util.concurrent.StructuredTaskScope.open(
                java.util.concurrent.StructuredTaskScope.Joiner.<Object, RuntimeException>awaitAllSuccessfulOrThrow(Failed::new)));
    }

    /**
     * A group where a failed task cancels nothing: the owner learns of a failure from the task itself and decides.
     *
     * @return the group, owned by the calling thread
     */
    @SuppressWarnings("preview")
    public static TaskGroup independent() {
        settle();
        return new TaskGroup(java.util.concurrent.StructuredTaskScope.open(
                java.util.concurrent.StructuredTaskScope.Joiner.<Object>allUntil(_ -> false)));
    }

    // A scope keeps the scoped value bindings its owner has when it opens, and a fork refuses to start a task when
    // the owner's are not the same object then. A thread that never bound a scoped value holds a mark for none, which
    // the first binding on it, by any library, leaves replaced by an empty set: a binding between the open and a fork
    // would then fail the fork. The thread binds once here, before the scope opens, so the scope keeps the empty set
    private static void settle() {
        ScopedValue.where(SETTLING, Boolean.TRUE).run(() -> {
            // nothing: the binding itself settles the thread
        });
    }

    /**
     * Starts a task on a new virtual thread of the group.
     *
     * @param task the task
     */
    @SuppressWarnings("preview")
    public void fork(Runnable task) {
        scope.fork(task);
    }

    /**
     * Waits until every task has ended, or, in a {@link #failFast()} group, until one has failed.
     *
     * @throws InterruptedException when the owner is interrupted while it waits
     * @throws RuntimeException     the failure of the first task that failed, as it threw it
     * @throws Error                the error of the first task that failed
     */
    @SuppressWarnings("preview")
    public void join() throws InterruptedException {
        joining = true;
        try {
            scope.join();
        } catch (Failed failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) cause;
        }
    }

    /**
     * Cancels the tasks that still run and waits until every task of the group has ended.
     */
    @SuppressWarnings("preview")
    @Override
    public void close() {
        if (!joining) {
            // the owner leaves before it joined, on a failure: a join on an interrupted thread ends at once and lets
            // the close cancel the tasks, where a close alone would refuse a scope that was never joined. The
            // owner's own interrupt status is kept as it was
            boolean interrupted = Thread.interrupted();
            Thread.currentThread().interrupt();
            try {
                scope.join();
            } catch (InterruptedException _) {
                // the join took the interrupt this close set: it is set again, so the thread is interrupted however
                // the join ended, and then cleared and put back as the owner had it, below
                Thread.currentThread().interrupt();
            } catch (RuntimeException _) {
                // the tasks are cancelled below; the owner is already on its way out with its own failure
            }
            Thread.interrupted();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        scope.close();
    }
}
