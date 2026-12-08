package io.descoped.dc.core;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.core.engine.PageMark;
import io.descoped.dc.core.executor.TerminationException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.MaskinportenSimulator;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.Simulator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * An engine test written as text: the harness of a case. A case has the text of a specification, a source the test
 * scripts ({@link ScriptedSource}: what it answers, and the record of every request it got), and a content store that
 * is read back. A test asserts only what a caller can see: the stream and its pages, the requests the source got, and
 * how each run ended. It names no class of the engine, so the test holds whatever the engine does inside.
 * <p>
 * The specification's requests go to {@link #ORIGIN}, which the worker sends to the scripted source. The store is a
 * {@code rawdata} store in memory, opened for the case and closed with it; every run of the case writes to it, so a
 * second run resumes where the first left off.
 * <p>
 * Nothing waits without a bound: a run is awaited for at most 30 seconds, and {@link #await} for at most 20. Closing
 * the case stops the runs that have not ended and answers every held request.
 * <p>
 * Every run of a case shares the host limiters of the JVM, as the server's tasks do: two runs of a case on one host
 * press it together. A case starts them from nothing, and asserts when it closes that every place a run took at a
 * host was given back.
 * <p>
 * The worker's guard against addresses it must not reach resolves a host name with the case's resolver, never the
 * system's: a name has the addresses a test gives it ({@link Settings#resolve}), and any other none. So no case
 * resolves a real name.
 */
final class EngineCase implements AutoCloseable {

    /**
     * The origin of the scripted source in the text of a specification.
     */
    static final String ORIGIN = "https://source.test";

    private static final long RUN_SECONDS = 30;
    private static final long AWAIT_SECONDS = 20;
    // how long close waits for a run once it has interrupted the run's thread
    private static final long INTERRUPTED_SECONDS = 10;

    /**
     * How a run ended, as its observers hear it.
     */
    enum Status {
        COMPLETED, FAILED, CANCELED
    }

    private final Map<String, String> configuration = new LinkedHashMap<>();
    private final ContentStore store;
    private final List<Run> runs = new ArrayList<>();
    private final Settings settings = new Settings();
    private final List<Worker> built = new ArrayList<>();
    // the engine observers the case listens with, and the health of each run that has one
    private final List<EngineObserver> listeners = new ArrayList<>();
    private final Map<Run, AtomicReference<HealthWorkerResource>> healths = new IdentityHashMap<>();

    private EngineCase(TestUriResolver testServer) {
        Simulator.scripted().reset();
        HostLimiters.shared().clear();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", Simulator.hostMapping(testServer, ORIGIN, ScriptedSource.NAME));
        store = ContentStoreInitializer.open("rawdata", configuration);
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
     * The settings a caller gives the worker beside the text; they apply to the runs started after a change.
     *
     * @return the settings
     */
    Settings settings() {
        return settings;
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
        return begin(read(text), store, _ -> {
        });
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
     * Starts a run of a model on its own thread, on the case's store: one model the test keeps can run more than once,
     * and in more than one run at once.
     *
     * @param model the model of a specification, such as {@link #read(String)} gives
     * @return the run
     */
    Run start(Specification model) {
        return begin(model, store, _ -> {
        });
    }

    /**
     * Starts a run of a specification on its own thread, on the case's store, and gives the run's worker id to the
     * test first, before the run starts: so the test can listen for the run's events by that id, as the server's
     * health does.
     *
     * @param text        the text of the specification
     * @param beforeStart given the worker id before the run starts
     * @return the run
     */
    Run start(String text, Consumer<UUID> beforeStart) {
        return begin(read(text), store, beforeStart);
    }

    // a run of a model on a store, the worker id given to beforeStart before the run's thread starts
    private Run begin(Specification model, ContentStore store, Consumer<UUID> beforeStart) {
        AtomicReference<Status> status = new AtomicReference<>();
        AtomicReference<HealthWorkerResource> health = new AtomicReference<>();
        Worker worker = worker(model, settings.configuration(configuration), store, status, settings,
                settings.health ? healthObserver(store, health) : null);
        beforeStart.accept(worker.getWorkerId());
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
        if (settings.health) {
            healths.put(run, health);
        }
        thread.start();
        return run;
    }

    /**
     * The worker of a run: the one place that builds it. It is built from the model, as a caller does, and it tells
     * the status of the run when the run ends.
     */
    private static Worker worker(Specification model, Map<String, String> configuration, ContentStore store,
                                 AtomicReference<Status> status, Settings settings, WorkerObserver health) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(model)
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .shareHostLimits()
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(Status.valueOf(outcome.name()))));
        if (health != null) {
            builder.workerObserver(health);
        }
        settings.applyTo(builder);
        return builder.build();
    }

    /**
     * Builds the worker of a specification, with the case's settings, as {@link #start(String)} does, and does not run
     * it. The case holds the worker until it is closed, as a server holds a task it has not started.
     *
     * @param text the text of the specification
     */
    void buildOnly(String text) {
        built.add(worker(read(text), settings.configuration(configuration), store, new AtomicReference<>(), settings,
                null));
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
     * The paging values of the pages a feed kept in the page topic of a topic ({@code <topic>-pages}), in stream
     * order, each as its text: the page of each page mark.
     *
     * @param topic the topic
     * @return the paging values
     * @throws InterruptedException when the test is interrupted
     */
    List<String> pages(String topic) throws InterruptedException {
        return positions(topic + "-pages").stream().map(position -> String.valueOf(PageMark.parse(position).page()))
                .toList();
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
     * Sets a configuration key for the runs the case starts from now on, such as the number of worker threads
     * ({@code data.collector.worker.threads}) or the request timeout: {@code settings().configure(key, value)},
     * returning the case.
     *
     * @param key   the key
     * @param value its value
     * @return this case
     */
    EngineCase configure(String key, String value) {
        settings.configure(key, value);
        return this;
    }

    /**
     * Stops the runs that have not ended and waits for them, answers every held request, resets the source and closes
     * the store. A run that a stop does not end within its wait (a feed that waits for a page nobody asks for)
     * has its thread interrupted and is waited for a little more, so a failed test leaves no thread behind. An
     * interrupt of the closing thread ends the wait, and is kept. Last, it asserts that every run found each text and
     * query it evaluated in its worker's tables ({@link CompiledRun}).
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
                if (run.thread().isAlive()) {
                    run.thread().interrupt();
                    run.thread().join(TimeUnit.SECONDS.toMillis(INTERRUPTED_SECONDS));
                }
            }
            source().reset();
            built.clear();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            listeners.forEach(EngineObservers.instance()::remove);
            // the health monitor of a run that never reported its end is still among the engine's observers
            healths.values().stream().map(AtomicReference::get).filter(Objects::nonNull)
                    .forEach(health -> EngineObservers.instance().remove(health.getMonitor()));
            store.close();
        }
        // every run found each text and query it evaluated in the tables its worker compiled
        runs.forEach(run -> CompiledRun.assertCompiledNothing(run.worker()));
        // and gave back every place it took at a host
        assertEquals(0, HostLimiters.shared().openPasses(), "every place at a host is given back");
        // and left every host it joined, so no case's caps hold the next case's runs
        assertEquals(List.of(), HostLimiters.shared().hosts().stream().filter(host -> host.runs() > 0).toList(),
                "every run left its hosts");
    }

    /**
     * Listens to the engine with an observer, as a deployment adds one: it is added to the engine's observers now, hears
     * every event of every worker from then on, and is removed when the case closes.
     *
     * @param observer the observer
     */
    void listen(EngineObserver observer) {
        listeners.add(observer);
        EngineObservers.instance().add(observer);
    }

    /**
     * The health of a run started with {@link Settings#health()}: the resource the server lists in {@code /health} as
     * {@code worker-<id>}, made when the run starts.
     *
     * @param run the run
     * @return the resource, or {@code null} when the run has not started or has no health
     */
    HealthWorkerResource health(Run run) {
        AtomicReference<HealthWorkerResource> health = healths.get(run);
        return health == null ? null : health.get();
    }

    /**
     * A worker observer that gives a run its health as the server's {@code WorkerService} does: when the run starts, a
     * health resource of the worker with the store's monitor, its monitor added to the engine's observers; when the run
     * ends, the monitor removed.
     */
    private static WorkerObserver healthObserver(ContentStore store, AtomicReference<HealthWorkerResource> health) {
        return new WorkerObserver(observable -> {
            health.set(new HealthWorkerResource(observable.workerId(), store.monitor()));
            EngineObservers.instance().add(health.get().getMonitor());
        }, (observable, outcome) -> EngineObservers.instance().remove(health.get().getMonitor()));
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
         * The failure and its causes, outermost first, each as its class's simple name only.
         *
         * @return the classes
         */
        List<String> kinds() {
            List<String> chain = new ArrayList<>();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                chain.add(cause.getClass().getSimpleName());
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

    /**
     * An observer of a run that a caller adds beside the case's own: it hears the start and the end. Either may throw,
     * to show what a run does with an observer that fails.
     *
     * @param start  what it does when the run starts
     * @param finish what it does when the run ends, given how it ended
     */
    record Observer(Runnable start, Consumer<Status> finish) {
    }

    /**
     * What a caller gives the worker beside the text of a specification: headers, parameters, a topic, processors, a
     * directory of certificate bundles, observers, more configuration, more origins sent to the test server's simulated
     * sources, and whether a run closes its topics at its end. A case without settings runs a text as the server does,
     * but that its topics stay open, so that a test can read them.
     */
    static final class Settings {

        private static final String HOST_MAPPING = "data.collector.http.hostMapping";

        private final Map<String, String> configuration = new LinkedHashMap<>();
        private final List<String> routes = new ArrayList<>();
        private final Map<String, String> headers = new LinkedHashMap<>();
        private final Map<String, String> parameters = new LinkedHashMap<>();
        private final List<Class<? extends Processor>> processors = new ArrayList<>();
        private final List<Observer> observers = new ArrayList<>();
        private String topic;
        private Path certificates;
        private boolean closeTopics;
        private boolean health;
        private Integer iterations;
        private Integer readAhead;
        private boolean debug;
        private String previous;
        private Clock clock;
        private final Map<String, List<InetAddress>> addresses = new LinkedHashMap<>();
        private UnaryOperator<io.descoped.dc.core.http.Client> httpClient;

        /**
         * Gives a host name the addresses the worker's address guard resolves it to; a name no test gives one has
         * none.
         *
         * @param host      the host name
         * @param addresses the addresses, as literals
         * @return these settings
         */
        Settings resolve(String host, String... addresses) {
            this.addresses.put(host, Stream.of(addresses).map(InetAddress::ofLiteral).toList());
            return this;
        }

        /**
         * Adds a key of configuration, such as {@code spec.token}, which a specification reads as {@code setting 'token'}.
         *
         * @param key   the key
         * @param value the value
         * @return these settings
         */
        Settings configure(String key, String value) {
            configuration.put(key, value);
            return this;
        }

        /**
         * Sends the requests for one more origin to a simulated source of the test server.
         *
         * @param testServer the test server
         * @param origin     the origin, such as {@code https://api.example.no}
         * @param source     the simulated source's name
         * @return these settings
         */
        Settings route(TestUriResolver testServer, String origin, String source) {
            routes.add(Simulator.hostMapping(testServer, origin, source));
            return this;
        }

        /**
         * Sends the requests for both environments of Maskinporten to its simulator.
         *
         * @param testServer the test server
         * @return these settings
         */
        Settings maskinporten(TestUriResolver testServer) {
            routes.add(MaskinportenSimulator.hostMapping(testServer));
            return this;
        }

        /**
         * Sends the requests for the scripted OAuth provider's issuer, and its mTLS alias while it runs TLS, to it.
         *
         * @param testServer the test server
         * @return these settings
         */
        Settings oauth(TestUriResolver testServer) {
            routes.add(OAuthProvider.hostMapping(testServer));
            return this;
        }

        /**
         * Adds pairs of the host mapping setting as they are given, such as the scripted OAuth provider's issuer over
         * TLS ({@code OAuthProvider.issuerOverTls()}).
         *
         * @param pairs the pairs, joined with {@code ;}
         * @return these settings
         */
        Settings mapping(String pairs) {
            routes.add(pairs);
            return this;
        }

        /**
         * Binds a credential to the issuers it may go to, as an operator does
         * ({@code data.collector.credentials.<name>.issuers}).
         *
         * @param credential the name of the credential: a certificate bundle, a key or a client secret
         * @param issuers    the issuers
         * @return these settings
         */
        Settings bind(String credential, String... issuers) {
            return configure("data.collector.credentials." + credential + ".issuers", String.join(",", issuers));
        }

        /**
         * Binds a secret a specification reads as a value ({@code secret 'name'}) to the origins of the requests it may
         * go into, as an operator does ({@code data.collector.credentials.<name>.origins}).
         *
         * @param secret  the name of the secret
         * @param origins the origins
         * @return these settings
         */
        Settings bindOrigins(String secret, String... origins) {
            return configure("data.collector.credentials." + secret + ".origins", String.join(",", origins));
        }

        /**
         * Gives the worker a secrets provider ({@code safe-configuration}) that holds the secrets, written to a file of
         * the directory, one line each.
         *
         * @param directory where the file of secrets is written
         * @param secrets   each secret's name and value
         * @return these settings
         */
        Settings secrets(Path directory, Map<String, String> secrets) {
            StringBuilder text = new StringBuilder();
            secrets.forEach((name, value) -> {
                if (value.contains("\n")) {
                    throw new IllegalArgumentException("A secret of the file is one line: " + name);
                }
                text.append(name).append('=').append(value).append('\n');
            });
            Path file = directory.resolve("dc.secrets");
            try {
                Files.writeString(file, text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            configure("data.collector.secrets.provider", "safe-configuration");
            return configure("data.collector.secrets.property-resource-path", file.toString());
        }

        /**
         * Wraps the worker's HTTP client, for a test that holds the requests and responses dc made.
         *
         * @param wrapper what wraps it
         * @return these settings
         */
        Settings httpClient(UnaryOperator<io.descoped.dc.core.http.Client> wrapper) {
            httpClient = wrapper;
            return this;
        }

        /**
         * Gives the worker a header of its own.
         *
         * @param name  the header's name
         * @param value its value
         * @return these settings
         */
        Settings header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        /**
         * Gives a parameter of the specification a value, as a task does: as text.
         *
         * @param name  the parameter's name
         * @param value its value, given as its text
         * @return these settings
         */
        Settings parameter(String name, Object value) {
            parameters.put(name, String.valueOf(value));
            return this;
        }

        /**
         * Gives the worker a topic of its own.
         *
         * @param topic the topic
         * @return these settings
         */
        Settings topic(String topic) {
            this.topic = topic;
            return this;
        }

        /**
         * Makes a run of a crawl a recrawl of an earlier crawl's topic: the task setting {@code previous}.
         *
         * @param earlier the topic, or {@code null} for none
         * @return these settings
         */
        Settings previous(String earlier) {
            this.previous = earlier;
            return this;
        }

        /**
         * Gives the runs a clock, which a crawl with {@code revisit after} reads the time from.
         *
         * @param time the clock
         * @return these settings
         */
        Settings clock(Clock time) {
            this.clock = time;
            return this;
        }

        /**
         * Registers a processor class, which a {@code process} step names by its qualified name.
         *
         * @param processor the class
         * @return these settings
         */
        Settings processor(Class<? extends Processor> processor) {
            processors.add(processor);
            return this;
        }

        /**
         * Gives the worker a directory of certificate bundles, as the server gives it one.
         *
         * @param directory the directory
         * @return these settings
         */
        Settings certificates(Path directory) {
            certificates = directory;
            return this;
        }

        /**
         * Adds an observer after the case's own.
         *
         * @param observer the observer
         * @return these settings
         */
        Settings observer(Observer observer) {
            observers.add(observer);
            return this;
        }

        /**
         * Makes a run close its topics at its end, as the server's runs do.
         *
         * @return these settings
         */
        Settings closeTopicsAtEnd() {
            closeTopics = true;
            return this;
        }

        /**
         * Gives each run a health resource, as the server gives each of its workers one; {@link EngineCase#health(Run)}
         * reads it.
         *
         * @return these settings
         */
        Settings health() {
            health = true;
            return this;
        }

        /**
         * Gives the worker a limit of its own on the stream: the worker's {@code stopAtNumberOfIterations}.
         *
         * @param limit the limit, or {@code null} for none
         * @return these settings
         */
        Settings stopAtNumberOfIterations(Integer limit) {
            iterations = limit;
            return this;
        }

        /**
         * Gives the worker the most pages a feed reads ahead: the task setting {@code read-ahead}.
         *
         * @param pages the pages
         * @return these settings
         */
        Settings readAhead(int pages) {
            readAhead = pages;
            return this;
        }

        /**
         * Makes the worker log each response, as the task setting {@code debug} does.
         *
         * @return these settings
         */
        Settings debug() {
            debug = true;
            return this;
        }

        // the case's configuration with the keys and the routes of the settings
        Map<String, String> configuration(Map<String, String> base) {
            Map<String, String> all = new LinkedHashMap<>(base);
            all.putAll(configuration);
            for (String route : routes) {
                all.merge(HOST_MAPPING, route, (mapping, more) -> mapping + ";" + more);
            }
            return all;
        }

        void applyTo(Worker.WorkerBuilder builder) {
            if (httpClient != null) {
                WorkerInternals.httpClient(builder, httpClient);
            }
            Map<String, List<InetAddress>> given = Map.copyOf(addresses);
            WorkerInternals.addressResolver(builder, host -> {
                List<InetAddress> resolved = given.get(host);
                if (resolved == null) {
                    throw new UnknownHostException("a name the case gives no address");
                }
                return resolved;
            });
            headers.forEach(builder::header);
            parameters.forEach(builder::parameter);
            processors.forEach(builder::processor);
            for (Observer observer : observers) {
                builder.workerObserver(new WorkerObserver(observable -> observer.start().run(),
                        (observable, outcome) -> observer.finish().accept(Status.valueOf(outcome.name()))));
            }
            if (topic != null) {
                builder.topic(topic);
            }
            builder.previous(previous);
            if (clock != null) {
                WorkerInternals.clock(builder, clock);
            }
            if (certificates != null) {
                builder.buildCertificateFactory(certificates);
            }
            if (closeTopics) {
                builder.keepContentStoreOpenOnWorkerCompletion(false);
            }
            if (iterations != null) {
                builder.stopAtNumberOfIterations(iterations);
            }
            if (readAhead != null) {
                builder.readAhead(readAhead);
            }
            if (debug) {
                builder.debug(true);
            }
        }
    }
}
