package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.core.EngineCase.Observer;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a run closes and deletes when it ends (K1, K2, K3, A23). Each test is the text
 * of a specification (EngineCase) against a source it scripts. The run's store is the case's, wrapped, given to the
 * worker as the server gives it, and writes down the calls that open and close (the producers it opens, the discard
 * of the topic, the topics closed, a close of the store); an observer writes down when it hears the end. When the
 * topic is discarded, the test also writes down whether the threads the run started (its HTTP client's) have
 * ended. A store the worker makes itself is made through the service loader, which in this module (a
 * named module) cannot be given a recording provider: its place in the order is pinned in data-collector-samples
 * (RunEndMadeStorePinTest); that it is closed is pinned in data-collector-server (WorkerClosesWhatItOpenedTest).
 *
 * A response body streamed to a file (items split with json-items) is deleted when the steps of its function have
 * ended, or when its request fails (K1, X4), so a long-running server does not fill its disk with the feeds it
 * downloads.
 */
@ExtendWith(TestServerExtension.class)
class RunEndPinsTest {

    static final String TOPIC = EngineEdgePinsTest.TOPIC;
    static final String PRODUCER = "producer ";
    static final String DISCARD = "discard ";
    static final String CLOSE_TOPIC = "closeTopic ";
    static final String THREADS_ENDED = "the pool's and the HTTP client's threads have ended";
    static final String PAGES_TOPIC = TOPIC + "-pages";
    // the names the JDK gives the threads of an HTTP client
    static final Pattern CLIENT_THREAD = Pattern.compile("HttpClient-\\d+-.+");
    // a file Files.createTempFile names: a random UUID and .tmp
    static final Pattern TEMP_FILE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}.*\\.tmp");

    @Inject
    TestServer testServer;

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
            } catch (InterruptedException _) {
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

    // the store, but that the publish to the topic that holds the position stops the run first, then publishes
    static ContentStore stoppingAt(ContentStore store, String topic, String position, Runnable stop) {
        return proxy(ContentStore.class, (proxy, method, args) -> {
            if ("publish".equals(method.getName()) && topic.equals(args[0])
                    && List.of((String[]) args[1]).contains(position)) {
                stop.run();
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

    // one run of the pages of EngineEdgePinsTest (the document of 1002 refused the given number of times) on the case's
    // store wrapped; the calls written down, and the observer's end. With a held target, the run is stopped (as the
    // server stops a task) while the source holds that request.
    List<String> runEnd(int refusals, boolean closeTopics, String heldTarget, WorkerStatus expected) throws InterruptedException {
        List<String> calls = new CopyOnWriteArrayList<>();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> EngineEdgePinsTest.pages(request, refusals));
            engineCase.settings().readAhead(1);
            engineCase.settings().observer(new Observer(() -> {
            }, status -> calls.add("finish " + status)));
            if (closeTopics) {
                engineCase.settings().closeTopicsAtEnd();
            }
            ScriptedSource.Hold hold = heldTarget == null ? null : engineCase.source().hold("GET", heldTarget);
            Set<Thread> before = Set.copyOf(Thread.getAllStackTraces().keySet());
            Run run = engineCase.start(EngineEdgePinsTest.SPECIFICATION, recording(engineCase.store(), calls, before));
            if (hold != null) {
                try {
                    assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the source holds " + heldTarget);
                    run.stop();
                } finally {
                    hold.release();
                }
            }
            Ending ending = run.awaitEnd();
            assertEquals(expected, ending.status(), ending.causes()::toString);
            assertFalse(engineCase.store().isClosed(), "a store given to the worker is never closed by it");
        }
        return calls;
    }

    // the producers of the topic and of its page topic are opened first. At the end the pool and the HTTP client
    // have stopped before the topic's unpublished content is discarded; then the topic and the page topic are closed,
    // and the observers hear the end last: the same for a run that completes, fails or is stopped
    @Test
    @Timeout(120)
    void thatARunThatCompletesFailsOrIsStoppedClosesInThisOrder() throws Exception {
        for (WorkerStatus status : List.of(WorkerStatus.COMPLETED, WorkerStatus.FAILED, WorkerStatus.CANCELED)) {
            List<String> calls = switch (status) {
                case COMPLETED -> runEnd(0, true, null, status);
                case FAILED -> runEnd(3, true, null, status);
                case CANCELED -> runEnd(0, true, EngineEdgePinsTest.SECOND_PAGE, status);
                case RUNNING -> throw new AssertionError("a run does not end as running");
            };
            assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, THREADS_ENDED, DISCARD + TOPIC,
                    CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + PAGES_TOPIC, "finish " + status), calls, status.name());
        }
    }

    // when the topics are kept open (as EngineCase keeps them by default) no topic is closed; the rest is as with
    // them closed
    @Test
    @Timeout(120)
    void thatARunThatKeepsItsStoreOpenClosesNoTopic() throws Exception {
        assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + PAGES_TOPIC, THREADS_ENDED, DISCARD + TOPIC, "finish COMPLETED"),
                runEnd(0, false, null, WorkerStatus.COMPLETED));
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

    // the test leaves nothing behind: the files a run left are deleted when they are counted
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

    // a list of two entries that holds its target, which names the run, so the file can be told from others in the
    // directory; the first "fail" times it is asked, 500 with the target
    static Answer array(Received request) {
        String target = request.target();
        if (request.repeat() < Integer.parseInt(request.query("fail"))) {
            return Answer.json(500, "{\"error\": \"" + target + "\"}");
        }
        return Answer.json("[{\"id\": \"1\", \"target\": \"" + target + "\"}, {\"id\": \"2\", \"target\": \"" + target + "\"}]");
    }

    // a request whose items are split with json-items, so its body is streamed to a file; fail=n: the source answers
    // 500 the first n times. Each run has a topic of its own, named for n.
    static WorkerStatus download(EngineCase engineCase, String run, int fail) throws InterruptedException {
        return engineCase.run("""
                specification RUN-END "download" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "run-end-%2$d"

                  get download "https://source.test/array?run=%s&fail=%d" {
                    items json-items key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(run, fail)).status();
    }

    // X4: a streamed body leaves no file after a run that completed, a retry or a failure
    @Test
    @Timeout(120)
    void thatAStreamedBodyLeavesNoFileAfterARunARetryAndAFailure() throws Exception {
        int left = 0;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(RunEndPinsTest::array);

            String completed = UUID.randomUUID().toString();
            assertEquals(WorkerStatus.COMPLETED, download(engineCase, completed, 0));
            assertEquals(left, countAndDelete(tempFilesHolding(completed)), "a completed run leaves no file");

            String retried = UUID.randomUUID().toString();
            assertEquals(WorkerStatus.COMPLETED, download(engineCase, retried, 1));
            assertEquals(left, countAndDelete(tempFilesHolding(retried)), "a retry leaves no file");

            String failed = UUID.randomUUID().toString();
            assertEquals(WorkerStatus.FAILED, download(engineCase, failed, 3));
            assertEquals(left, countAndDelete(tempFilesHolding(failed)),
                    "a run whose request is refused on every attempt leaves no file");

            assertEquals(List.of("1", "2"), engineCase.positions("run-end-0"));
            assertEquals(List.of("1", "2"), engineCase.positions("run-end-1"));
            assertEquals(List.of(), engineCase.positions("run-end-3"));
        }
    }
}
