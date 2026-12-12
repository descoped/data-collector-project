package io.descoped.dc.core.executor;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.ProcessStep;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.engine.ModelEngine;
import io.descoped.dc.core.engine.Settings;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.core.util.ConfigurationMap;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * What a worker's run needs of the engine ({@link ModelEngine}): the worker does everything around the run itself (it
 * tells its observers, opens its topics, reads what is committed, discards what a failed run buffered, closes its
 * client, its topics and a store it made), and asks the engine for the rest. It holds plain values: the setup of the
 * engine, the run's topic, store, client and committed positions, and what the event of the run's start tells. The
 * engine runs on virtual threads, and ends everything it started before {@link #execute()} returns.
 */
final class ModelEngineRun {

    private static final String WORKER_THREADS = "data.collector.worker.threads";

    private final ConfigurationMap configuration;
    private final String startKind;
    private final String startId;
    private final Map<String, List<String>> specificationHeaders;
    private final int threads;
    private final boolean keepsPages;
    // the setup of the next run, and the engine of the run that runs now, which a stop reaches
    private volatile ModelEngine.Setup setup;
    private volatile ModelEngine engine;
    private final AtomicBoolean stopped = new AtomicBoolean();

    /**
     * A run of the model a setup holds.
     *
     * @param setup   the setup of the engine, with the model, its compiled texts and queries, the topic, the store,
     *                the client, the configuration and the committed positions
     * @param threads the number of threads the event of the run's start tells ({@link #threads(ConfigurationMap)})
     */
    ModelEngineRun(ModelEngine.Setup setup, int threads) {
        this.setup = setup;
        this.configuration = setup.configuration();
        Specification model = setup.model();
        Function start = model.functions().get(model.start());
        this.startKind = kind(start);
        this.startId = start.id();
        this.specificationHeaders = texts(model.sourceHeaders());
        this.threads = threads;
        this.keepsPages = keepsPages(model);
    }

    /**
     * The number of items the run works on at once: the configured {@code data.collector.worker.threads}, or the
     * processors plus two when it is not set or is {@code -1}. The event of the run's start tells it.
     *
     * @param configuration the configuration
     * @return the number
     * @throws NumberFormatException    if the setting is not a number
     * @throws IllegalArgumentException if the setting is less than 1 and not {@code -1}
     */
    static int threads(ConfigurationMap configuration) {
        int configured = configuration.contains(WORKER_THREADS) ? Integer.parseInt(configuration.get(WORKER_THREADS))
                : -1;
        int threads = configured == -1 ? Runtime.getRuntime().availableProcessors() + 2 : configured;
        if (threads < 1) {
            throw new IllegalArgumentException(WORKER_THREADS + " is less than 1 and not -1");
        }
        return threads;
    }

    /**
     * The names of the processors the start function reaches, in the order a walk from it first reaches them; a
     * process in a function nothing reaches never runs, and its name is not resolved.
     *
     * @param model the model, checked
     * @return the names
     */
    static Set<String> processorNames(Specification model) {
        Set<String> names = new LinkedHashSet<>();
        new Walk(model, step -> {
            if (step instanceof ProcessStep process) {
                names.add(process.processor());
            }
        }).function(model.start());
        return names;
    }

    // whether the start function reaches a feed, which keeps its pages, or the specification has a crawl, the start
    // or beside its journey, which keeps its commit records
    private static boolean keepsPages(Specification model) {
        Set<String> reached = new LinkedHashSet<>();
        new Walk(model, _ -> {
        }, reached).function(model.start());
        return reached.stream().map(model.functions()::get).anyMatch(Feed.class::isInstance)
                || model.functions().values().stream().anyMatch(Crawl.class::isInstance);
    }

    // a function's kind as the event of the run's start names it: Feed, or the method of a request (Get, Post, Put or
    // Delete)
    private static String kind(Function function) {
        return switch (function) {
            case Feed _ -> "Feed";
            case Crawl _ -> "Crawl";
            case Journey _ -> "Journey";
            case Connector _ -> "Connector";
            case Request request -> {
                String method = request.method().name();
                yield method.charAt(0) + method.substring(1).toLowerCase(Locale.ROOT);
            }
        };
    }

    private static Map<String, List<String>> texts(Map<String, List<Value>> headers) {
        Map<String, List<String>> texts = new LinkedHashMap<>();
        headers.forEach((name, values) -> texts.put(name, values.stream().map(ModelEngineRun::text).toList()));
        return texts;
    }

    private static String text(Value value) {
        return value.text();
    }

    /**
     * The topic of the run: the worker's, or else the specification's.
     *
     * @return the topic
     */
    String topic() {
        return setup.topic();
    }

    /**
     * The content store the run writes to.
     *
     * @return the store
     */
    ContentStore contentStore() {
        return setup.contentStore();
    }

    /**
     * The HTTP client of the run, which the worker closes when the run ends.
     *
     * @return the client
     */
    Client client() {
        return setup.client();
    }

    /**
     * What an earlier run of the topic committed, which the worker reads before the run.
     *
     * @return the positions
     */
    TopicState committed() {
        return setup.committed();
    }

    /**
     * Whether the run reaches a feed, which keeps its pages, or runs a crawl, which keeps its commit records, so that
     * the worker opens the page topic too.
     *
     * @return {@code true} when it does
     */
    boolean keepsPages() {
        return keepsPages;
    }

    /**
     * Tells the engine observers that the run starts, and what it is set up with: the headers the worker was given, or
     * else the specification's as written, masked. The engine tells its events to the engine observers as this
     * worker's.
     *
     * @param worker the worker
     */
    void runStarted(WorkerEvent worker) {
        setup = setup.withEvents(new EngineObserverEvents(worker.workerId()));
        Map<String, List<String>> headers = setup.workerHeaders().isEmpty()
                ? specificationHeaders
                : setup.workerHeaders();
        RunEvent.Settings settings = new RunEvent.Settings(
                seconds(Settings.connectTimeout(configuration)),
                seconds(Settings.requestTimeout(configuration)),
                ModelEngine.masking(configuration, setup.model()).headers(headers),
                setup.model().certificate(),
                threads,
                threads);
        EngineObservers.instance().runStarted(new RunEvent(worker, Instant.now(),
                new FunctionEvent(worker.workerId(), startKind, startId), setup.topic(), settings));
    }

    // a timeout as the event of the run's start tells it, in whole seconds rounded up, so a part of a second is not
    // told as no timeout (0)
    static int seconds(Duration timeout) {
        long seconds = timeout.toSeconds() + (timeout.toNanosPart() == 0 ? 0 : 1);
        return (int) Math.min(Integer.MAX_VALUE, seconds);
    }

    /**
     * Runs the specification on the calling thread, and returns when the run has ended and nothing of it runs any
     * more. A stop that came before the engine was made stops it at once.
     */
    void execute() {
        ModelEngine run = new ModelEngine(setup);
        engine = run;
        if (stopped.get()) {
            run.stop();
        }
        run.run();
    }

    /**
     * Asks the run to stop.
     */
    void stop() {
        stopped.set(true);
        ModelEngine run = engine;
        if (run != null) {
            run.stop();
        }
    }

    /**
     * A walk of the steps a function reaches, depth first, in the order of the model: each function once, the first
     * time a call reaches it, its steps and the steps inside items and each, and a called function at its call.
     */
    private static final class Walk {

        private final Specification model;
        private final Consumer<Step> visitor;
        private final Set<String> reached;

        Walk(Specification model, Consumer<Step> visitor) {
            this(model, visitor, new LinkedHashSet<>());
        }

        Walk(Specification model, Consumer<Step> visitor, Set<String> reached) {
            this.model = model;
            this.visitor = visitor;
            this.reached = reached;
        }

        void function(String id) {
            Function function = model.functions().get(id);
            if (function == null || !reached.add(id)) {
                return;
            }
            switch (function) {
                case Request request -> steps(request.steps());
                case Feed feed -> steps(feed.steps());
                case Crawl _, Connector _ -> {
                    // a crawl and a connector have no steps
                }
                case Journey journey -> steps(journey.steps());
            }
        }

        private void steps(List<Step> steps) {
            steps.forEach(this::step);
        }

        private void step(Step step) {
            visitor.accept(step);
            switch (step) {
                case Call call -> function(call.target());
                case Items items -> steps(items.steps());
                case Each each -> steps(each.steps());
                default -> {
                    // no step under it
                }
            }
        }
    }
}
