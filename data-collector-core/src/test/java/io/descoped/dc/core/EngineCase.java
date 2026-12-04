package io.descoped.dc.core;

import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.service.provider.api.ProviderConfigurator;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * An engine test written as text: the harness of a case. A case has the text of a specification, a source the test
 * scripts ({@link ScriptedSource}: what it answers, and the record of every request it got), and a content store that
 * is read back. A test asserts only what a caller can see: the stream and its pages, the requests the source got, and
 * how each run ended. It names no node, builder, context, handler or executor class of today's engine, so the same
 * test runs on any engine that runs the text.
 * <p>
 * The specification's requests go to {@link #ORIGIN}, which the worker sends to the scripted source. The store is a
 * {@code rawdata} store in memory, opened for the case and closed with it; every run of the case writes to it, so a
 * second run resumes where the first left off.
 * <p>
 * Nothing waits without a bound: a run is awaited for at most 30 seconds, and {@link #await} for at most 20. Closing
 * the case stops the runs that have not ended and answers every held request.
 */
final class EngineCase implements AutoCloseable {

    /**
     * The origin of the scripted source in the text of a specification.
     */
    static final String ORIGIN = "https://source.test";

    /**
     * The system property that will choose the engine a case runs on. Today there is one engine.
     */
    static final String ENGINE = "dc.engine";

    private static final String NODE_ENGINE = "nodes";
    private static final long RUN_SECONDS = 30;
    private static final long AWAIT_SECONDS = 20;

    /**
     * How a run ended, as its observers hear it.
     */
    enum Status {
        COMPLETED, FAILED, CANCELED
    }

    private final Map<String, String> configuration = new LinkedHashMap<>();
    private final ContentStore store;
    private final List<Run> runs = new ArrayList<>();

    private EngineCase(TestUriResolver testServer) {
        Simulator.scripted().reset();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", Simulator.hostMapping(testServer, ORIGIN, ScriptedSource.NAME));
        store = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration);
    }

    /**
     * Starts a case: the scripted source is reset and a store is opened.
     *
     * @param testServer the test server
     * @return the case
     */
    static EngineCase of(TestUriResolver testServer) {
        return new EngineCase(testServer);
    }

    /**
     * The source of the case, to script and to read the requests it got.
     *
     * @return the source
     */
    ScriptedSource source() {
        return Simulator.scripted();
    }

    /**
     * The store every run of the case writes to.
     *
     * @return the store
     */
    ContentStore store() {
        return store;
    }

    /**
     * Starts a run of a specification on its own thread, on the case's store.
     *
     * @param text the text of the specification
     * @return the run
     */
    Run start(String text) {
        return start(text, store);
    }

    /**
     * Starts a run of a specification on its own thread, on a given store.
     *
     * @param text  the text of the specification
     * @param store the store the run writes to, such as the case's store wrapped
     * @return the run
     */
    Run start(String text, ContentStore store) {
        AtomicReference<Status> status = new AtomicReference<>();
        Worker worker = worker(read(text), configuration, store, status);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                worker.run();
            } catch (RuntimeException | Error e) {
                failure.set(e);
            }
        }, "engine-case-run");
        Run run = new Run(worker, thread, status, failure);
        runs.add(run);
        thread.start();
        return run;
    }

    /**
     * Runs a specification on the case's store until it ends.
     *
     * @param text the text of the specification
     * @return how it ended
     * @throws InterruptedException when the test is interrupted
     */
    Ending run(String text) throws InterruptedException {
        return start(text).awaitEnd();
    }

    /**
     * Runs a specification on a given store until it ends.
     *
     * @param text  the text of the specification
     * @param store the store the run writes to
     * @return how it ended
     * @throws InterruptedException when the test is interrupted
     */
    Ending run(String text, ContentStore store) throws InterruptedException {
        return start(text, store).awaitEnd();
    }

    /**
     * The worker of a run: the one place that builds it, and so the one place that will choose the engine. It reads
     * the model, as a caller does, and tells the status of the run when the run ends.
     */
    private static Worker worker(Specification model, Map<String, String> configuration, ContentStore store,
                                 AtomicReference<Status> status) {
        String engine = System.getProperty(ENGINE, NODE_ENGINE);
        if (!NODE_ENGINE.equals(engine)) {
            fail("No engine " + engine + ": the only engine is " + NODE_ENGINE);
        }
        return Worker.newBuilder()
                .specification(model)
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(Status.valueOf(outcome.name()))))
                .build();
    }

    /**
     * The model of a text; a text with a diagnostic fails the test with it.
     *
     * @param text the text of a specification
     * @return the model
     */
    static Specification read(String text) {
        ReadResult read = SpecificationReader.read("case.dc", text);
        if (read.hasErrors()) {
            fail("the text has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }

    /**
     * The messages of a topic of the case's store, in stream order, read until none comes within a second.
     *
     * @param topic the topic
     * @return the messages
     * @throws InterruptedException when the test is interrupted
     */
    List<Message> messages(String topic) throws InterruptedException {
        List<Message> messages = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                Map<String, byte[]> contents = new LinkedHashMap<>();
                for (String key : buffer.keys()) {
                    contents.put(key, buffer.get(key));
                }
                messages.add(new Message(buffer.position(), contents));
            }
        }
        return messages;
    }

    /**
     * The positions of a topic of the case's store, in stream order.
     *
     * @param topic the topic
     * @return the positions
     * @throws InterruptedException when the test is interrupted
     */
    List<String> positions(String topic) throws InterruptedException {
        return messages(topic).stream().map(Message::position).toList();
    }

    /**
     * Waits, at most 20 seconds, for a state the test can see, and fails when it does not come.
     *
     * @param condition the state
     * @param what      what the test waits for
     */
    static void await(BooleanSupplier condition, String what) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AWAIT_SECONDS);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        assertTrue(condition.getAsBoolean(), what);
    }

    /**
     * Stops the runs that have not ended and waits for them, answers every held request, resets the source and closes
     * the store. An interrupt ends the wait, and is kept.
     */
    @Override
    public void close() {
        try {
            source().releaseAll();
            for (Run run : runs) {
                if (run.thread().isAlive()) {
                    run.stop();
                    run.thread().join(TimeUnit.SECONDS.toMillis(RUN_SECONDS));
                }
            }
            source().reset();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            store.close();
        }
    }

    /**
     * A run on its own thread.
     *
     * @param worker  the worker
     * @param thread  the thread
     * @param status  the status its observer heard, {@code null} until it ends
     * @param failure what the run threw
     */
    record Run(Worker worker, Thread thread, AtomicReference<Status> status, AtomicReference<Throwable> failure) {

        /**
         * Asks the run to stop, as the server stops a task.
         */
        void stop() {
            worker.terminate();
        }

        /**
         * Whether the run has ended: its observer heard the status.
         *
         * @return whether it has ended
         */
        boolean hasEnded() {
            return status.get() != null;
        }

        /**
         * Waits, at most 30 seconds, for the run to end, and fails when it does not.
         *
         * @return how it ended
         * @throws InterruptedException when the test is interrupted
         */
        Ending awaitEnd() throws InterruptedException {
            thread.join(TimeUnit.SECONDS.toMillis(RUN_SECONDS));
            assertFalse(thread.isAlive(), "the run ends");
            return new Ending(status.get(), failure.get());
        }
    }

    /**
     * How a run ended.
     *
     * @param status  the status its observers heard
     * @param failure what the run threw, or {@code null}
     */
    record Ending(Status status, Throwable failure) {

        /**
         * The failure and its causes, outermost first, each as its class's simple name and its message.
         *
         * @return the chain
         */
        List<String> causes() {
            List<String> chain = new ArrayList<>();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                chain.add(cause.getClass().getSimpleName() + ": " + cause.getMessage());
            }
            return chain;
        }

        /**
         * Whether the run was stopped: the failure, or one of its causes, is a {@link TerminationException}.
         *
         * @return whether it was stopped
         */
        boolean isStopped() {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof TerminationException) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * A message of a topic.
     *
     * @param position the position
     * @param contents each content key with its bytes
     */
    record Message(String position, Map<String, byte[]> contents) {

        /**
         * The content of a key as UTF-8 text.
         *
         * @param key the key
         * @return the text, or {@code null} when the message has no such content
         */
        String text(String key) {
            byte[] content = contents.get(key);
            return content == null ? null : new String(content, StandardCharsets.UTF_8);
        }
    }
}
