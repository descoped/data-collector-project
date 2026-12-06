package io.descoped.dc.core.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the engine relies on of a task group, and so of the JDK's structured task scope, a preview API: a change of
 * the JDK that breaks one of these fails here, and not in a run.
 */
class TaskGroupTest {

    private static final ScopedValue<String> VALUE = ScopedValue.newInstance();

    // runs the owner's work on a new thread, which has never bound a scoped value, and gives what it threw
    private static Throwable onANewThread(Runnable work) throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread owner = Thread.ofPlatform().start(() -> {
            try {
                work.run();
            } catch (Throwable e) {
                thrown.set(e);
            }
        });
        owner.join(TimeUnit.SECONDS.toMillis(20));
        assertFalse(owner.isAlive(), "the owner has ended");
        return thrown.get();
    }

    // a library that binds a scoped value on the owner between the open and a fork must not make the fork refuse
    // (TaskGroup.settle)
    @Test
    @Timeout(30)
    void thatAForkStartsAfterAScopedValueWasBoundOnTheOwnerSinceTheGroupOpened() throws InterruptedException {
        AtomicBoolean ran = new AtomicBoolean();

        Throwable thrown = onANewThread(() -> {
            try (TaskGroup group = TaskGroup.failFast()) {
                ScopedValue.where(VALUE, "bound").run(() -> assertEquals("bound", VALUE.get()));
                group.fork(() -> ran.set(true));
                group.join();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });

        assertNull(thrown);
        assertTrue(ran.get(), "the task ran");
    }

    @Test
    @Timeout(30)
    void thatTheFirstFailureCancelsTheOtherTasksAndIsThrownAsItWas() throws InterruptedException {
        IllegalStateException failure = new IllegalStateException("the first failure");
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();

        Throwable thrown = onANewThread(() -> {
            try (TaskGroup group = TaskGroup.failFast()) {
                group.fork(() -> {
                    waiting.countDown();
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException _) {
                        interrupted.set(true);
                    }
                });
                group.fork(() -> {
                    try {
                        waiting.await();
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                    throw failure;
                });
                group.join();
            } catch (InterruptedException e) {
                throw new IllegalArgumentException(e);
            }
        });

        assertSame(failure, thrown);
        assertTrue(interrupted.get(), "the task that waited was interrupted, and had ended when the group closed");
    }

    @Test
    @Timeout(30)
    void thatAnOwnerThatLeavesBeforeItJoinedCancelsItsTasksAndKeepsItsOwnFailure() throws InterruptedException {
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicBoolean ownerInterrupted = new AtomicBoolean(true);

        Throwable thrown = onANewThread(() -> {
            try {
                try (TaskGroup group = TaskGroup.failFast()) {
                    group.fork(() -> {
                        waiting.countDown();
                        try {
                            new CountDownLatch(1).await();
                        } catch (InterruptedException _) {
                            interrupted.set(true);
                        }
                    });
                    await(waiting);
                    throw new UnsupportedOperationException("the owner's own failure");
                }
            } finally {
                ownerInterrupted.set(Thread.currentThread().isInterrupted());
            }
        });

        assertInstanceOf(UnsupportedOperationException.class, thrown);
        assertTrue(interrupted.get(), "the task was interrupted, and had ended when the group closed");
        assertFalse(ownerInterrupted.get(), "the owner is not left interrupted");
    }

    @Test
    @Timeout(30)
    void thatInAnIndependentGroupAFailedTaskCancelsNothing() throws InterruptedException {
        CountDownLatch failed = new CountDownLatch(1);
        AtomicBoolean completed = new AtomicBoolean();

        Throwable thrown = onANewThread(() -> {
            try (TaskGroup group = TaskGroup.independent()) {
                group.fork(() -> {
                    failed.countDown();
                    throw new IllegalStateException("a failure the owner does not see here");
                });
                group.fork(() -> {
                    await(failed);
                    completed.set(!Thread.currentThread().isInterrupted());
                });
                group.join();
            } catch (InterruptedException e) {
                throw new IllegalArgumentException(e);
            }
        });

        assertNull(thrown);
        assertTrue(completed.get(), "the other task ran to its end and was not interrupted");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
