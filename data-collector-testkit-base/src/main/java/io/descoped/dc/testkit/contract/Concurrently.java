package io.descoped.dc.testkit.contract;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Work the contracts run on many threads at once, as the items of a run do: each thread starts when all are ready, and
 * the threads are waited for in their order, so the failure the test gets is that of the first thread, by number, that
 * failed, not the one that failed first in time; the others' failures are not reported.
 */
final class Concurrently {

    private static final long SECONDS = 60;

    /**
     * The work of one thread.
     */
    @FunctionalInterface
    interface Work {
        /**
         * Does the work of a thread.
         *
         * @param thread the number of the thread, from 0
         * @throws Exception when the work fails
         */
        void run(int thread) throws Exception;
    }

    private Concurrently() {
    }

    /**
     * Runs the work on threads of their own, all at once, and waits for every one.
     *
     * @param threads how many threads
     * @param work    the work of each
     * @throws Exception the failure of the thread of the lowest number that failed, as it was thrown
     */
    // not closed: close() waits for every thread, and a thread a contract finds stuck would hold the test for ever;
    // the pool is stopped at once in the finally instead
    @SuppressWarnings("java:S2095")
    static void run(int threads, Work work) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                int number = thread;
                done.add(pool.submit(() -> {
                    ready.countDown();
                    ready.await();
                    work.run(number);
                    return null;
                }));
            }
            for (Future<?> future : done) {
                try {
                    future.get(SECONDS, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof Exception exception) {
                        throw exception;
                    }
                    if (e.getCause() instanceof Error error) {
                        throw error;
                    }
                    throw e;
                } catch (TimeoutException e) {
                    throw new AssertionError("a thread did not end within " + SECONDS + " seconds", e);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
