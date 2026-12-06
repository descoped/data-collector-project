package io.descoped.dc.test.server;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Keeps every thread of the JVM's common pool busy until it is closed, as one long task does on a machine with one
 * or two processors, where the pool has one thread. A test holds the pool this way to show that the work it starts
 * does not need the pool: work given to the pool meanwhile never starts.
 */
public final class BusyCommonPool implements AutoCloseable {

    private final CountDownLatch release = new CountDownLatch(1);
    private final List<ForkJoinTask<?>> blockers = new ArrayList<>();

    private BusyCommonPool() {
    }

    /**
     * Fills the common pool with tasks that wait until {@link #close()}, and checks that a task given to the pool
     * after them does not start.
     *
     * @return the hold on the pool
     * @throws InterruptedException  when the caller is interrupted
     * @throws IllegalStateException when the pool still runs a new task
     */
    public static BusyCommonPool hold() throws InterruptedException {
        BusyCommonPool busy = new BusyCommonPool();
        // the pool is let go on every way out but the one that holds it, an interrupt among them
        boolean held = false;
        try {
            // more tasks than the pool has threads: the rest wait in its queue
            int tasks = 2 * Math.max(1, ForkJoinPool.getCommonPoolParallelism()) + 2;
            for (int i = 0; i < tasks; i++) {
                busy.blockers.add(ForkJoinPool.commonPool().submit(busy::await));
            }
            CompletableFuture<Void> probe = CompletableFuture.runAsync(() -> {
            });
            probe.get(500, TimeUnit.MILLISECONDS);
            throw new IllegalStateException("The common pool still runs a new task: it is not held");
        } catch (TimeoutException _) {
            held = true;
            return busy;
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            if (!held) {
                busy.close();
            }
        }
    }

    private void await() {
        try {
            release.await();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Lets the pool go: the tasks that held it end, and what was queued behind them runs.
     */
    @Override
    public void close() {
        release.countDown();
        blockers.forEach(ForkJoinTask::join);
    }
}
