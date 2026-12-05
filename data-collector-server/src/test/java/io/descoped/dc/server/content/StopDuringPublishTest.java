package io.descoped.dc.server.content;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A stop while a publish runs: the stop interrupts the run's threads, and one of them can be inside
 * ContentStore.publish of the rawdata filesystem provider. A run of the test server's feed is stopped many times, each
 * time from inside a publish picked at random, so the run's threads are interrupted while that publish writes; each
 * stopped run is resumed after its last entry, on the same store, as a server runs one task after another. At the end
 * every position is on the stream once, in order, and no run failed: an interrupt never breaks the store. The feed
 * gives a whole page of 10 from any position below its end, so the stream ends near the feed's end, not on it.
 */
@ExtendWith(TestServerExtension.class)
class StopDuringPublishTest {

    static final String TOPIC = "stop-during-publish";
    static final int ENTRIES = 300;
    static final int STOPS = 25;

    @Inject
    TestServer testServer;

    // the feed to its end, in pages of 10 from the position after the topic's last, read ahead 15, each entry stored
    Specification specification() {
        return SpecificationTexts.read("""
                specification stop-during-publish "pages" {
                  topic "stop-during-publish"
                  header accept = "application/xml"

                  var nextPosition = ${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}

                  paginate loop {
                    cursor fromPosition = nextPosition
                    until nextPosition is null
                    read-ahead 15
                    call page()
                  }

                  get page "%s?position=${fromPosition}&pageSize=10&stopAt=%d" {
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                    next nextPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }
                }
                """.formatted(testServer.testURL("/api/events"), ENTRIES));
    }

    // the store, but that the publish a countdown reaches stops the worker first, then publishes
    static ContentStore stopping(ContentStore store, AtomicInteger countdown, AtomicReference<Worker> worker) {
        return (ContentStore) Proxy.newProxyInstance(ContentStore.class.getClassLoader(), new Class<?>[]{ContentStore.class},
                (proxy, method, args) -> {
                    if ("publish".equals(method.getName()) && countdown.decrementAndGet() == 0) {
                        worker.get().terminate();
                    }
                    return invoke(method, store, args);
                });
    }

    static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // a run on the store; its status, as the worker tells its observers
    static WorkerStatus run(Specification specification, Map<String, String> configuration, ContentStore store,
                            AtomicReference<Worker> running) {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        Worker worker = Worker.newBuilder()
                .specification(specification)
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, finished) -> status.set(finished)))
                .build();
        running.set(worker);
        try {
            worker.run();
        } catch (RuntimeException e) {
            // a stopped run throws; its status tells why it ended
        } finally {
            Thread.interrupted();
        }
        return status.get();
    }

    @Test
    @Timeout(300)
    void thatAStopDuringAPublishLosesNoPositionAndWritesNoneTwice() throws Exception {
        Path root = Path.of("target", "stop-during-publish-test", UUID.randomUUID().toString()).toAbsolutePath();
        Path store = Files.createDirectories(root.resolve("store"));
        Map<String, String> configuration = CrashResumeTest.configuration(store, Files.createDirectories(root.resolve("temp")));
        // a failure names its seed: -Dstop.seed=<seed> runs the same stops again
        long seed = Long.getLong("stop.seed", new Random().nextLong());
        Random random = new Random(seed);
        List<WorkerStatus> statuses = new ArrayList<>();

        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            AtomicInteger countdown = new AtomicInteger();
            AtomicReference<Worker> worker = new AtomicReference<>();
            ContentStore stopping = stopping(contentStore, countdown, worker);
            for (int stop = 0; stop < STOPS; stop++) {
                countdown.set(1 + random.nextInt(8));
                statuses.add(run(specification(), configuration, stopping, worker));
            }
            countdown.set(Integer.MIN_VALUE);
            assertEquals(WorkerStatus.COMPLETED, run(specification(), configuration, stopping, worker), "seed " + seed);
        }

        assertTrue(statuses.contains(WorkerStatus.CANCELED), () -> "seed " + seed + ": runs were stopped " + statuses);
        statuses.forEach(status -> assertNotEquals(WorkerStatus.FAILED, status, () -> "seed " + seed + ": " + statuses));
        Map<String, String> reading = CrashResumeTest.configuration(store, Files.createDirectories(root.resolve("temp-reader")));
        List<Long> positions;
        try (ContentStore reader = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", reading)) {
            positions = CrashResumeTest.positions(reader, TOPIC);
        }
        // the feed gives a whole page from any position below its end, and a resumed run's pages start wherever it
        // resumed, so the stream ends between one before the feed's end (a run resumed on a multiple of 10) and a few
        // entries after it
        long last = positions.isEmpty() ? 0 : positions.getLast();
        assertTrue(last >= ENTRIES - 1, () -> "seed " + seed + ": the stream reaches its end, at " + last);
        assertEquals(LongStream.rangeClosed(1, last).boxed().toList(), positions, () -> "seed " + seed
                + ": every entry once, in order");
    }
}
