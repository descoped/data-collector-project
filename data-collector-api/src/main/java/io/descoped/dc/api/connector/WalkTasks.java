package io.descoped.dc.api.connector;

/**
 * Work of a walk at once, on dc's threads ({@link WalkContext#tasks}): each piece on a thread of its own, at most
 * {@code data.collector.worker.threads} at once in the run (a piece waits for a place of the run before its work
 * starts; work forked from work runs under its place). The first piece that fails cancels the others, and
 * {@link #join()} throws its failure. A stop of the run cancels every piece. Only the thread that made the group forks
 * into it and joins it.
 */
public interface WalkTasks extends AutoCloseable {

    /**
     * A piece of work.
     */
    @FunctionalInterface
    interface Work {

        /**
         * Does the work.
         *
         * @throws InterruptedException when the thread is interrupted while it waits: the work was cancelled
         */
        void run() throws InterruptedException;
    }

    /**
     * Starts a piece of work on a thread of dc's, which does the work once the run has a place for it: the fork
     * returns at once.
     *
     * @param work the work
     * @throws IllegalStateException when the group is joined or closed, or called from another thread than the one
     *                               that made it
     */
    void fork(Work work);

    /**
     * Waits until every piece has ended, or one has failed.
     *
     * @throws InterruptedException when the thread is interrupted while it waits
     * @throws RuntimeException     the failure of the first piece that failed, as it threw it
     */
    void join() throws InterruptedException;

    /**
     * Cancels the pieces that still run and waits until each has ended.
     */
    @Override
    void close();
}
