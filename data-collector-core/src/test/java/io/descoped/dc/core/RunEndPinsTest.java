package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.controller.CaptureController;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.jsonToken;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a run closes and deletes when it ends, on the engine as it is. The run's content store is given to the
 * worker, as the server gives it, and writes down the calls that open and close (the producers it opens, the discard of
 * the topic, the topics closed, a close of the store); the worker observer writes down when it hears the end. When the
 * topic is discarded, the test also writes down whether the threads the run started (its pool's, and its HTTP client's)
 * have ended. A store the worker makes itself is made through the service loader, which in this module (a named
 * module) cannot be given a recording provider: its place in the order is pinned in data-collector-samples
 * (RunEndMadeStorePinTest); that it is closed is pinned in data-collector-server (WorkerClosesWhatItOpenedTest).
 *
 * A response body streamed to a file (a Sequence that splits with a token query) is never deleted: the file stays in
 * the temporary directory after the run, whether the run completed, retried the request or failed. A defect, I
 * believe: a long-running server fills its disk with every feed it downloaded.
 */
@ExtendWith(TestServerExtension.class)
class RunEndPinsTest {

    static final String RECORDING = OldEngineOnlyPinsTest.RECORDING;
    static final String TOPIC = "run-end";
    static final String PRODUCER = "producer ";
    static final String DISCARD = "discard ";
    static final String CLOSE_TOPIC = "closeTopic ";
    static final String DOWNLOAD = "download";
    static final String THREADS_ENDED = "the pool's and the HTTP client's threads have ended";
    static final String PAGES_TOPIC = TOPIC + "-pages";
    // the names the JDK gives the threads of an HTTP client
    static final Pattern CLIENT_THREAD = Pattern.compile("HttpClient-\\d+-.+");
    // a file Files.createTempFile names: a random UUID and .tmp
    static final Pattern TEMP_FILE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}.*\\.tmp");

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "discarding");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, OldEngineOnlyPinsTest.ORIGIN, RECORDING));
        return configuration;
    }

    // the run's threads, given ten seconds together to end: the threads other than the caller's that called the store (the
    // pool's), and the HTTP client's, started since the snapshot. Ended when the pool had threads (so the check is not
    // empty) and each thread has ended. A thread of the client that ended before this looks is no longer listed by
    // the JVM, so none of them left is as good as each of them ended
    static String threadsOfTheRun(Set<Thread> storeCallers, Set<Thread> before) {
        Set<Thread> pool = new HashSet<>(storeCallers);
        pool.remove(Thread.currentThread());
        Set<Thread> client = new HashSet<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (!before.contains(thread) && CLIENT_THREAD.matcher(thread.getName()).matches()) {
                client.add(thread);
            }
        }
        List<String> alive = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        for (Thread thread : Stream.concat(pool.stream(), client.stream()).toList()) {
            try {
                thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (thread.isAlive()) {
                alive.add(thread.getName());
            }
        }
        return !pool.isEmpty() && alive.isEmpty() ? THREADS_ENDED
                : "pool threads " + pool.size() + ", client threads " + client.size() + ", alive " + alive;
    }

    // the store, writing down each producer opened through its stream, a discard of a whole topic (with the state of
    // the run's threads first), each topic closed and a close of the store; it keeps the threads that call it
    static ContentStore recording(ContentStore store, List<String> calls, Set<Thread> before) {
        Set<Thread> storeCallers = ConcurrentHashMap.newKeySet();
        ContentStream stream = store.contentStream();
        ContentStream recordingStream = proxy(ContentStream.class, (proxy, method, args) -> {
            if ("producer".equals(method.getName())) {
                calls.add(PRODUCER + args[0]);
            }
            return invoke(method, stream, args);
        });
        return proxy(ContentStore.class, (proxy, method, args) -> {
            storeCallers.add(Thread.currentThread());
            switch (method.getName()) {
                case "contentStream" -> {
                    return recordingStream;
                }
                case "discard" -> {
                    if (args.length == 1) {
                        calls.add(threadsOfTheRun(storeCallers, before));
                        calls.add(DISCARD + args[0]);
                    }
                }
                case "closeTopic" -> calls.add(CLOSE_TOPIC + args[0]);
                case "close" -> calls.add("close");
                default -> {
                    // not written down
                }
            }
            return invoke(method, store, args);
        });
    }

    static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // one run on a store given to the worker; the calls written down, and the worker observer's end. With a held
    // target, the run is stopped (terminate(), as the server stops a task) while the source holds that request.
    List<String> runEnd(String prefix, boolean keepContentStoreOpen, String heldTarget) throws InterruptedException {
        RecordedSource.reset(RECORDING);
        List<String> calls = new CopyOnWriteArrayList<>();
        ContentStore store = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", configuration());
        try {
            Set<Thread> before = Set.copyOf(Thread.getAllStackTraces().keySet());
            Worker worker = Worker.newBuilder()
                    .specification(OldEngineOnlyPinsTest.pages(prefix, TOPIC, false))
                    .configuration(configuration())
                    .contentStore(recording(store, calls, before))
                    .keepContentStoreOpenOnWorkerCompletion(keepContentStoreOpen)
                    .workerObserver(new WorkerObserver(observable -> {
                    }, (observable, status) -> calls.add("finish " + status)))
                    .build();
            if (heldTarget == null) {
                runToItsEnd(worker);
            } else {
                stop(worker, heldTarget);
            }
            assertFalse(store.isClosed(), "a store given to the worker is never closed by it");
        } finally {
            store.close();
        }
        return calls;
    }

    static void runToItsEnd(Worker worker) {
        try {
            worker.run();
        } catch (RuntimeException _) {
            // the failure is the worker observer's
        }
    }

    static void stop(Worker worker, String heldTarget) throws InterruptedException {
        RecordedSource.hold(RECORDING, "GET", heldTarget);
        Thread thread = new Thread(() -> runToItsEnd(worker), "run-end-pin");
        thread.start();
        try {
            assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the source holds " + heldTarget);
            worker.terminate();
        } finally {
            RecordedSource.release(RECORDING);
        }
        thread.join(TimeUnit.SECONDS.toMillis(30));
        assertFalse(thread.isAlive(), "the run ends");
    }

    // the producers of the topic and of its page topic are opened first. At the end the pool and the HTTP client
    // have stopped before the topic's unpublished content is discarded; then the topic and the page topic are closed,
    // and the observers hear the end last: the same for a run that completes, fails or is stopped
    @Test
    @Timeout(120)
    void thatARunThatCompletesFailsOrIsStoppedClosesInThisOrder() throws Exception {
        for (String[] run : new String[][]{{"COMPLETED", OldEngineOnlyPinsTest.PAGES, null}, {"FAILED", "failure", null},
                {"CANCELED", OldEngineOnlyPinsTest.PAGES, "/pages/items?page=1"}}) {
            assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, THREADS_ENDED, DISCARD + TOPIC,
                            CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + PAGES_TOPIC, "finish " + run[0]),
                    runEnd(run[1], false, run[2]), run[0]);
        }
    }

    // with keepContentStoreOpenOnWorkerCompletion the topics stay open; the rest is as without it
    @Test
    @Timeout(120)
    void thatARunThatKeepsItsStoreOpenClosesNoTopic() throws Exception {
        assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, THREADS_ENDED, DISCARD + TOPIC, "finish COMPLETED"),
                runEnd(OldEngineOnlyPinsTest.PAGES, true, null));
    }

    // ---- temporary files ----

    // the files in the temporary directory, named as Files.createTempFile names them, that hold the text
    static List<Path> tempFilesHolding(String text) {
        Path directory = Path.of(System.getProperty("java.io.tmpdir"));
        try (Stream<Path> files = Files.list(directory)) {
            return files
                    .filter(file -> TEMP_FILE.matcher(file.getFileName().toString()).matches())
                    .filter(file -> holds(file, text))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the test does not add to what it pins: the files the runs left are deleted when it has counted them
    static int countAndDelete(List<Path> files) {
        for (Path file : files) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return files.size();
    }

    static boolean holds(Path file, String text) {
        try {
            return Files.isRegularFile(file) && Files.size(file) < 65536
                    && Files.readString(file, StandardCharsets.UTF_8).contains(text);
        } catch (IOException | UncheckedIOException _) {
            // a file another process deletes or does not let us read is not this run's
            return false;
        }
    }

    // a GET whose Sequence splits with a token query, so its body is streamed to a file; the target names the run, so
    // the file can be told from others in the directory. fail=n: the source answers 500 the first n times
    SpecificationBuilder download(String run, int fail) {
        return Specification.start("RUN-END", DOWNLOAD, DOWNLOAD)
                .configure(context().topic("run-end-download"))
                .function(get(DOWNLOAD)
                        .url(testServer.testURL(CaptureController.CONTEXT_PATH + "/array?run=" + run + "&fail=" + fail))
                        .validate(status().success(200))
                        .pipe(sequence(jsonToken()).expected(jqpath(".id")))
                        .pipe(parallel(jsonToken())
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}"))));
    }

    Worker downloadWorker(String run, int fail) {
        return Worker.newBuilder()
                .specification(download(run, fail))
                .configuration(configuration())
                .header("Authorization", testServer.authorization().orElseThrow())
                .build();
    }

    @Test
    @Timeout(120)
    void thatAStreamedBodyIsLeftInTheTemporaryDirectoryAfterARunARetryAndAFailure() {
        CaptureController.reset();
        String completed = UUID.randomUUID().toString();
        downloadWorker(completed, 0).run();
        assertEquals(1, countAndDelete(tempFilesHolding(completed)), "a completed run leaves its file");

        String retried = UUID.randomUUID().toString();
        downloadWorker(retried, 1).run();
        assertEquals(1, countAndDelete(tempFilesHolding(retried)), "a retry writes the same file again, and leaves it");

        String failed = UUID.randomUUID().toString();
        Worker failing = downloadWorker(failed, 3);
        assertThrows(RuntimeException.class, failing::run);
        assertEquals(1, countAndDelete(tempFilesHolding(failed)), "a run whose request is refused on every attempt leaves its file");
    }
}
