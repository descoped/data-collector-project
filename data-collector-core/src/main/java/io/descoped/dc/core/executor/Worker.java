package io.descoped.dc.core.executor;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.certificate.BusinessSSLResource;
import io.descoped.dc.core.compile.CompiledModel;
import io.descoped.dc.core.compile.ParameterValues;
import io.descoped.dc.core.content.ObservedContentStore;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.Settings;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Headers;
import io.descoped.dc.core.http.HostMappingClient;
import io.descoped.dc.core.http.ObservedClient;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.util.OwnThread;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Runs one specification: runs its start function on an engine, publishes to the content store, reports to the engine
 * observers and tells the worker observers when it starts and finishes. Made with {@link #newBuilder()}.
 * <p>
 * The worker does everything around a run itself, in this order: it tells its observers that it starts, opens its
 * topics, reads what an earlier run committed, runs the engine, tells the engine observers how the run ended, closes
 * its client, discards what a failed run buffered, closes its topics and a store it made, and tells its observers that
 * it finished. The engine ({@code io.descoped.dc.core.engine}) is built from the model and plain values alone.
 */
public class Worker {

    private static final Logger LOG = LoggerFactory.getLogger(Worker.class);
    private static final String CONTENT_STORE = "data.collector.content.store";
    private static final String HTTP_HOST_MAPPING = "data.collector.http.host-mapping";
    private static final String HTTP_ATTEMPTS = "data.collector.http.attempts";
    private static final String HTTP_RETRY_WAIT = "data.collector.http.retry-wait";
    private final UUID workerId;
    private final String specificationId;
    private final String name;
    private final List<WorkerObserver> workerObservers;
    // the services of the worker, which the builder registered
    private final Services services;
    // the run of the engine
    private final ModelEngineRun engine;
    private final boolean keepContentStoreOpenOnWorkerCompletion;
    // the worker made its content store, so it closes it when it ends (C1)
    private final boolean closeContentStoreOnWorkerCompletion;
    // the page topic whose producer the worker opened, or null (C2)
    private String pageTopic;

    // a worker with a new id, made by the builder. The observers are told when the worker starts and finishes; the
    // engine observers first when it starts, and last when it finishes. closeContentStoreOnWorkerCompletion: the
    // builder made the content store, and nobody else holds it
    private Worker(String specificationId, String name, List<WorkerObserver> workerObservers, Services services,
                   ModelEngineRun engine, boolean keepContentStoreOpenOnWorkerCompletion,
                   boolean closeContentStoreOnWorkerCompletion) {
        this.specificationId = specificationId;
        this.name = name;
        this.workerObservers = withEngineObservers(name, workerObservers);
        this.workerId = TimeOrderedIds.generate();
        this.services = services;
        this.engine = engine;
        this.keepContentStoreOpenOnWorkerCompletion = keepContentStoreOpenOnWorkerCompletion;
        this.closeContentStoreOnWorkerCompletion = closeContentStoreOnWorkerCompletion;
        // the worker's services name the worker
        services.register(WorkerEvent.class, workerEvent());
    }

    private WorkerEvent workerEvent() {
        return new WorkerEvent(workerId, specificationId, name);
    }

    // the engine observers hear of the worker through a worker observer of their own, the first one
    private static List<WorkerObserver> withEngineObservers(String name, List<WorkerObserver> workerObservers) {
        EngineObservers engineObservers = EngineObservers.instance();
        List<WorkerObserver> observers = new ArrayList<>(workerObservers.size() + 1);
        observers.add(new WorkerObserver(
                observable -> engineObservers.workerStarted(new WorkerEvent(observable.workerId(), observable.specificationId(), name)),
                (observable, status) -> engineObservers.workerFinished(new WorkerEvent(observable.workerId(), observable.specificationId(), name), status.name())));
        observers.addAll(workerObservers);
        return observers;
    }

    /**
     * Creates a worker builder.
     *
     * @return the builder
     */
    public static WorkerBuilder newBuilder() {
        return new WorkerBuilder();
    }

    /**
     * The topic a worker built from a model, with these values given for its parameters, publishes to, found without
     * building one: the model is checked ({@link SpecificationCheck#of(Specification, Map)}), the defaults of the
     * other parameters are evaluated, and the topic is filled in with the values, as {@link WorkerBuilder#build()}
     * does. It makes no HTTP client, opens no topic and resolves no processor or certificate bundle, so a server can
     * learn a task's topic before it decides to run it.
     *
     * @param model         the model of the specification
     * @param parameters    the values given for its parameters, as text
     * @param configuration the configuration, whose keys under {@code data.collector.settings.} the settings of the specification read
     * @param store         the content store whose rule decides what a topic name is, which the topic and its page
     *                      topic must meet
     * @return the topic, a topic name
     * @throws PlanException      when the check finds an error in the model
     * @throws ParameterException when the default of a parameter cannot be evaluated, or the topic filled in is null
     *                            somewhere or is not a topic name the store takes
     */
    public static String topic(Specification model, Map<String, String> parameters, Map<String, String> configuration,
                               ContentStore store) {
        SpecificationCheck check = SpecificationCheck.of(model, parameters);
        if (check.hasErrors()) {
            throw new PlanException(check.diagnostics());
        }
        Values values = Values.of(new ConfigurationMap(new LinkedHashMap<>(configuration)));
        return requireTopicName(store, filledTopic(model, values, parameterValues(model, values, parameters)));
    }

    // the values of the parameters: those given, read as the types of their defaults, and the others' defaults, each
    // evaluated once
    static Map<String, Object> parameterValues(Specification model, Values values, Map<String, String> given) {
        try {
            return ModelEngine.parameters(model, values, WorkerBuilder.typed(model, given));
        } catch (EvaluationException e) {
            throw new ParameterException(e.getMessage(), e);
        }
    }

    // the specification's topic filled in with the values of the parameters, which must make a topic name; the
    // message does not show it
    static String filledTopic(Specification model, Values values, Map<String, Object> parameters) {
        String topic;
        try {
            topic = ModelEngine.topic(model, values, parameters);
        } catch (EvaluationException e) {
            throw new ParameterException(e.getMessage(), e);
        }
        return topic;
    }

    // the topic a store takes, and so does its page topic, which a run writes too: the rule is the store's own. The
    // message does not show the name, which may hold the values of the parameters
    static String requireTopicName(ContentStore store, String topic) {
        try {
            store.requireTopic(TopicState.pageTopic(topic));
            return store.requireTopic(topic);
        } catch (IllegalArgumentException _) {
            throw new ParameterException("The topic, filled in with the values of the parameters, is not a topic name"
                    + " the content store takes, or its page topic (the topic with \"" + TopicState.pageTopic("")
                    + "\" after it) is not", null);
        }
    }

    /**
     * The specification's id.
     *
     * @return the id
     */
    public String getSpecificationId() {
        return specificationId;
    }

    /**
     * The topic the worker publishes to: the one its builder was given, or else the specification's.
     *
     * @return the topic
     */
    public String topic() {
        return engine.topic();
    }

    /**
     * The specification's name.
     *
     * @return the name
     */
    public String getSpecificationName() {
        return name;
    }

    /**
     * The worker's id.
     *
     * @return the id
     */
    public UUID getWorkerId() {
        return workerId;
    }

    // the worker's services, which the builder registered: the configuration, the content store, the HTTP client, the
    // certificate factory when certificates are scanned, the processors (ProcessorRegistry), the compiled texts and
    // queries of the specification, the committed positions and the event that names the worker. A test reads them
    Services services() {
        return services;
    }

    // the producers of the worker's topic and of its page topic, where every listing, crawl, walk and journey keeps
    // its records
    private void openTopics() {
        String topic = engine.topic();
        ContentStore contentStore = engine.contentStore();
        if (topic == null || contentStore == null || contentStore.isClosed()) {
            return;
        }
        contentStore.contentStream().producer(topic);
        pageTopic = TopicState.pageTopic(topic);
        contentStore.contentStream().producer(pageTopic);
    }

    // the run's failure is the first one; a later one is suppressed under it
    private static void addFailure(AtomicReference<Throwable> failure, Throwable e) {
        if (!failure.compareAndSet(null, e)) {
            failure.get().addSuppressed(e);
        }
    }

    // tells the observers that started, last one first, that the run ended; one that throws does not keep the others
    // from hearing it: its exception is the run's failure when the run had none, and an Error goes on to the caller
    // after the others have heard
    private void finishObservers(List<WorkerObserver> startedObservers, WorkerStatus workerStatus, AtomicReference<Throwable> failure) {
        WorkerObservable workerObservable = new WorkerObservable(workerId, specificationId);
        finishObservers(startedObservers.reversed().iterator(), workerObservable, workerStatus, failure);
    }

    private static void finishObservers(Iterator<WorkerObserver> observers, WorkerObservable workerObservable, WorkerStatus workerStatus, AtomicReference<Throwable> failure) {
        if (!observers.hasNext()) {
            return;
        }
        try {
            observers.next().finish(workerObservable, workerStatus);
        } catch (RuntimeException e) {
            addFailure(failure, e);
        } finally {
            finishObservers(observers, workerObservable, workerStatus, failure);
        }
    }

    // the client is the worker's own: closed when the run ends, so its threads and connections do not outlive it
    // (half of C8); a request a server never answered is aborted. A client that fails to close does not keep the
    // topics and the store from closing
    private void closeClient(AtomicReference<Throwable> failure) {
        Client client = engine.client();
        if (client == null) {
            return;
        }
        try {
            client.close();
        } catch (RuntimeException e) {
            addFailure(failure, e);
        }
    }

    /**
     * Runs the worker on the calling thread: tells the observers it starts, runs the engine, which runs the start
     * function with the values of the specification's parameters, and returns
     * when nothing of the run runs any more; then it closes the topic (unless the content store is kept open). Before
     * that it tells the engine observers the outcome ({@link WorkerStatus#CANCELED} when stopped,
     * {@link WorkerStatus#FAILED} on another failure); last it tells the observers, in reverse order, that it finished.
     * A failure is rethrown, a checked exception wrapped in a {@link WorkerException}.
     */
    public void run() {
        // the observers whose start returned: each is told once that the run ended, also when a later one threw
        List<WorkerObserver> startedObservers = new ArrayList<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            if (!workerObservers.isEmpty()) {
                if (LOG.isDebugEnabled()) LOG.debug("[{}] Fire observer onStart", workerId);
                WorkerObservable workerObservable = new WorkerObservable(workerId, specificationId);
                for (WorkerObserver workerObserver : workerObservers) {
                    workerObserver.start(workerObservable);
                    startedObservers.add(workerObserver);
                }
            }

            if (LOG.isDebugEnabled()) LOG.debug("[{}] Run starts", workerId);
            engine.runStarted(workerEvent());

            // rawdata-client 3.2 (G1): a topic's last message is exact once a producer of it exists, also after a crash,
            // so the producers are opened before the worker or the specification's values read what is committed
            openTopics();

            // what an earlier run of the topic committed is never written again (#71)
            TopicState committed = engine.committed();
            if (committed != null) {
                committed.read(engine.contentStore(), engine.topic());
            }

            if (LOG.isDebugEnabled()) LOG.debug("[{}] Before the run of the engine", workerId);

            engine.execute();

            if (LOG.isDebugEnabled()) LOG.debug("[{}] After the run of the engine", workerId);

        } catch (InterruptedException e) {
            failure.set(e);
            Thread.currentThread().interrupt();
        } catch (Exception | Error e) {
            if (LOG.isDebugEnabled()) LOG.debug("[{}] Worker failure occurred!", workerId);
            failure.set(e);
        }
        // the run is finished on a thread that is not interrupted, so its topics are closed; it is interrupted again
        // after
        boolean interrupted = Thread.interrupted();
        try {
            finish(startedObservers, failure);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        Throwable throwable = failure.get();
        if (throwable instanceof RuntimeException runtimeException) {
            throw runtimeException;
        } else if (throwable instanceof Error error) {
            throw error;
        } else if (throwable instanceof Exception) {
            throw new WorkerException(throwable);
        }
    }

    // the end of a run, whether it failed or not: the outcome, the client, the discard, the topics and the store, and
    // the observers. What fails here is added to the run's failure, the first failure thrown and a later one
    // suppressed under it, so nothing here hides a failure before it, and each step runs when one before it fails
    private void finish(List<WorkerObserver> startedObservers, AtomicReference<Throwable> failure) {
        WorkerStatus workerStatus = null;
        boolean observersFinished = false;
        try {
            if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally update WorkerStatus", workerId);
            if (failure.get() == null) {
                workerStatus = WorkerStatus.COMPLETED;
            } else if (failure.get() instanceof TerminationException || failure.get().getCause() instanceof TerminationException) {
                workerStatus = WorkerStatus.CANCELED;
            } else {
                workerStatus = WorkerStatus.FAILED;
            }

            // before the topics are closed, so that the health monitor has the outcome before the worker
            // observers
            WorkerStatus ended = workerStatus;
            close(() -> EngineObservers.instance().runEnded(workerEvent(), ended.name(), Instant.now(), failure.get()), failure);

            closeClient(failure);
            // the secrets client of the run's credentials wipes what it holds; a later run opens it again
            CredentialStore credentials = services.get(CredentialStore.class);
            if (credentials != null) {
                close(credentials::close, failure);
            }

            ContentStore contentStore = engine.contentStore();
            // content this run buffered and did not publish is never published by a later run (#72): after the
            // run of the engine, so no entry of this run buffers more, and before onFinish, so a run the
            // observers start next is not touched
            String topic = engine.topic();
            if (topic != null && contentStore != null && !contentStore.isClosed()) {
                close(() -> contentStore.discard(topic), failure);
            }
            // the topics are closed once, after the run and the discard; a store the worker made is closed too, so
            // a later worker on the same topic is not refused as a second writer (C1, C2)
            if (!keepContentStoreOpenOnWorkerCompletion && contentStore != null && !contentStore.isClosed()) {
                if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally close topics", workerId);
                // each close runs even when the one before it fails, so a store the worker made always releases
                // its writer lock; a close that fails is added to the run's failure
                if (topic != null) {
                    close(() -> contentStore.closeTopic(topic), failure);
                }
                if (pageTopic != null) {
                    close(() -> contentStore.closeTopic(pageTopic), failure);
                }
                if (closeContentStoreOnWorkerCompletion) {
                    if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally close the content store the worker made", workerId);
                    close(contentStore::close, failure);
                }
            }

            if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally fire observer onFinish", workerId);
            observersFinished = true;
            finishObservers(startedObservers, workerStatus, failure);

        } catch (Exception e) {
            if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally exception occurred", workerId);
            addFailure(failure, e);

            if (!observersFinished) {
                finishObservers(startedObservers, workerStatus, failure);
            }
        }
    }

    // runs one close; its exception is added to the run's failure instead of thrown
    private static void close(Runnable close, AtomicReference<Throwable> failure) {
        try {
            close.run();
        } catch (RuntimeException e) {
            addFailure(failure, e);
        }
    }

    // the probe of one function with the worker's setup; then the worker's client and the secrets client of its
    // credentials are closed, as a run's end closes them. A close that fails is told by its class, and the result stays
    private Probe.Result probe(String function, Map<String, Object> arguments, Duration within) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            return engine.probe(function, arguments, within);
        } finally {
            closeClient(failure);
            CredentialStore credentials = services.get(CredentialStore.class);
            if (credentials != null) {
                close(credentials::close, failure);
            }
            if (failure.get() != null) {
                LOG.warn("A probe did not close what it opened: {}", failure.get().getClass().getName());
            }
        }
    }

    /**
     * Runs the worker on a thread of its own, named {@code dc-worker-<worker id>}: never in the JVM's common pool,
     * whose one thread on a machine with one or two processors a run would hold for as long as it lasts.
     *
     * @return the future of the run, which completes when the run has ended
     */
    public CompletableFuture<Void> runAsync() {
        return CompletableFuture
                .runAsync(this::run, OwnThread.named("dc-worker-" + workerId))
                .exceptionally(throwable -> {
                    if (throwable instanceof RuntimeException runtimeException) {
                        throw runtimeException;
                    }
                    if (throwable instanceof Error error) {
                        throw error;
                    }
                    throw new WorkerException(throwable);
                });
    }

    /**
     * Asks the worker to stop; a stop before the run starts stops it at once.
     */
    public void terminate() {
        engine.stop();
    }

    /**
     * Builds a {@link Worker} from the model of a specification and its configuration, content store, headers,
     * parameters and certificates.
     */
    public static class WorkerBuilder {

        /**
         * The configuration key of the default entry limit of a task.
         */
        public static final String TASK_LIMIT = "data.collector.task.limit";

        /**
         * The configuration key of the default read-ahead of a task.
         */
        public static final String TASK_READ_AHEAD = "data.collector.task.read-ahead";

        /**
         * The configuration key of whether a task logs each response by default.
         */
        public static final String TASK_DEBUG = "data.collector.task.debug";

        private static final Logger LOG = LoggerFactory.getLogger(WorkerBuilder.class);
        boolean printConfiguration;
        private Specification model;
        private ConfigurationMap configurationMap;
        private final Headers headers = new Headers();
        // each build() makes its own, so a worker closes and hands its processors what is its own alone
        private Services services;
        // the values given for the specification's parameters, as text
        private final Map<String, String> parameters = new LinkedHashMap<>();
        // the settings of the task, or null for the configuration's default
        private Integer numberOfIterations;
        private Integer readAhead;
        private Boolean debug;
        // of a recrawl, the topic of the earlier crawl
        private String previous;
        private Clock clock = Clock.systemUTC();
        private Path sslFactoryScanDirectory;
        private String sslFactoryBundleName;
        private String topicName;
        private final List<WorkerObserver> workerObservers = new ArrayList<>();
        private ContentStore contentStore;
        private boolean keepContentStoreOpenOnWorkerCompletion;
        private Supplier<? extends BusinessSSLResource> businessSSLResourceSupplier;
        private final Set<Class<? extends Processor>> processors = new LinkedHashSet<>();
        private boolean shareHostLimits;
        private AddressGuard.Resolver addressResolver = AddressGuard.Resolver.SYSTEM;
        private DestinationCheck destinationCheck;
        private UnaryOperator<Client> httpClient = UnaryOperator.identity();

        private WorkerBuilder() {
            // made by Worker.newBuilder()
        }

        /**
         * Sets the model of the specification to run. {@link #build()} checks and compiles it
         * ({@link SpecificationCheck#of(Specification)}), and refuses a model the check finds an error in. A model
         * cannot be changed, so one model can be given to any number of workers, also at once.
         *
         * @param model the model of the specification
         * @return this builder
         */
        public WorkerBuilder specification(Specification model) {
            this.model = model;
            return this;
        }

        /**
         * Sets the configuration, copied.
         *
         * @param configurationMap the configuration
         * @return this builder
         */
        public WorkerBuilder configuration(Map<String, String> configurationMap) {
            this.configurationMap = new ConfigurationMap(new LinkedHashMap<>(configurationMap));
            return this;
        }

        /**
         * Adds an observer of the worker's start and finish.
         *
         * @param observer the observer
         * @return this builder
         */
        public WorkerBuilder workerObserver(WorkerObserver observer) {
            this.workerObservers.add(observer);
            return this;
        }

        /**
         * Adds a header to the global request headers.
         *
         * @param name  the header's name
         * @param value the header's value
         * @return this builder
         */
        public WorkerBuilder header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        /**
         * Gives a parameter of the specification a value, as a task does ({@code PUT /tasks?name=value}), in place of
         * its default. The text is read as the type of the default (a whole number, {@code true} or {@code false}, or
         * the text itself), and is never evaluated, a text that holds <code>${...}</code> too. {@link #build()}
         * refuses a name that is not a parameter of the specification, and a text that does not read as its type.
         *
         * @param name  the parameter's name
         * @param value the value, as text
         * @return this builder
         */
        public WorkerBuilder parameter(String name, String value) {
            parameters.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, "value"));
            return this;
        }

        /**
         * Makes the worker scan the directory for certificate bundles; the bundle is the one named in the specification's
         * security configuration.
         *
         * @param scanDirectory the directory to scan
         * @return this builder
         */
        public WorkerBuilder buildCertificateFactory(Path scanDirectory) {
            this.sslFactoryScanDirectory = scanDirectory;
            return this;
        }

        /**
         * Makes the worker scan the directory for certificate bundles and use the named one.
         *
         * @param scanDirectory the directory to scan
         * @param bundleName    the bundle's name
         * @return this builder
         */
        public WorkerBuilder buildCertificateFactory(Path scanDirectory, String bundleName) {
            this.sslFactoryScanDirectory = scanDirectory;
            this.sslFactoryBundleName = bundleName;
            return this;
        }

        /**
         * Makes the worker take its certificate bundle from the supplier when no scan directory is set; the bundle is the
         * one named in the specification's security configuration unless a bundle name is set.
         *
         * @param businessSSLResourceSupplier supplies the bundle
         * @return this builder
         */
        public WorkerBuilder useBusinessSSLResourceSupplier(Supplier<? extends BusinessSSLResource> businessSSLResourceSupplier) {
            this.businessSSLResourceSupplier = businessSSLResourceSupplier;
            return this;
        }

        /**
         * Sets the topic to publish to; when none is set, the specification's topic is used.
         *
         * @param topicName the topic
         * @return this builder
         */
        public WorkerBuilder topic(String topicName) {
            this.topicName = topicName;
            return this;
        }

        /**
         * Sets the content store; when none is set, each {@link #build()} makes one from the configured content store. The
         * worker never closes a store set here (it may be shared, as the server's is); it closes a store it made when it
         * ends, unless {@link #keepContentStoreOpenOnWorkerCompletion(boolean)} is set.
         *
         * @param contentStore the content store
         * @return this builder
         */
        public WorkerBuilder contentStore(ContentStore contentStore) {
            this.contentStore = contentStore;
            return this;
        }

        /**
         * Leaves the worker's topics, and a content store the worker made, open when the worker ends. Use only when this
         * is intended: whoever reads the store afterwards must close it, or it leaks and keeps its topics' writer lock.
         *
         * @param keepContentStoreOpenOnWorkerCompletion whether the topics and a store the worker made are left open
         * @return this builder
         */
        public WorkerBuilder keepContentStoreOpenOnWorkerCompletion(boolean keepContentStoreOpenOnWorkerCompletion) {
            this.keepContentStoreOpenOnWorkerCompletion = keepContentStoreOpenOnWorkerCompletion;
            return this;
        }

        /**
         * The entry limit of the task, which ends the stream early: the count adds one for each page and one for each
         * entry fanned out, and once it has reached the limit, the stream ends before the next entry. The page it ends
         * in is not kept, so a later run writes the rest of it. Without it, the limit is the configuration's
         * {@value #TASK_LIMIT}, or none.
         *
         * @param numberOfIterations the limit of the count, 1 or more, or {@code null} for the configuration's; a
         *                           limit less than 1 is refused when the worker is built
         * @return this builder
         */
        public WorkerBuilder stopAtNumberOfIterations(Integer numberOfIterations) {
            this.numberOfIterations = numberOfIterations;
            return this;
        }

        /**
         * The read-ahead of the task: a feed asks for its next page while fewer positions than this are counted and
         * not yet released, so that pages are fetched while items run. Without it, the read-ahead is the
         * configuration's {@value #TASK_READ_AHEAD}, or 0, which asks for the next page once a page is complete.
         *
         * @param readAhead the read-ahead, 0 or more, or {@code null} for the configuration's; a read-ahead less than
         *                  0 is refused when the worker is built
         * @return this builder
         */
        public WorkerBuilder readAhead(Integer readAhead) {
            this.readAhead = readAhead;
            return this;
        }

        /**
         * Whether the run logs each response it fetches, at {@code INFO}: its status and URL, the variables, with
         * secret values masked, and the body. Without it, it is the configuration's {@value #TASK_DEBUG}, or off.
         *
         * @param debug whether to log, or {@code null} for the configuration's
         * @return this builder
         */
        public WorkerBuilder debug(Boolean debug) {
            this.debug = debug;
            return this;
        }

        /**
         * Makes the run of a crawl a recrawl: it compares with the topic of an earlier, ended crawl of the same name,
         * and writes {@code unchanged}, without the document, for an entry whose document that crawl has. The run
         * writes a topic of its own, and fails before it sends anything when the earlier topic holds no ended crawl of
         * the name. Resume it with the same earlier topic. {@link #build()} refuses it for a specification that is not
         * a crawl, a name that is not a topic name and the run's own topic.
         *
         * @param topic the topic of the earlier crawl, or {@code null} for none
         * @return this builder
         */
        public WorkerBuilder previous(String topic) {
            this.previous = topic;
            return this;
        }

        /**
         * Registers a processor's class, under its qualified name, for a {@code process} step that names a class that
         * no {@link io.descoped.dc.api.ProcessorProvider} registers by that name. The run finds such a class only when
         * it is registered here. A class that a provider registers is found
         * under the provider's name; registering it here has no effect.
         *
         * @param processorClass the processor's class
         * @return this builder
         */
        public WorkerBuilder processor(Class<? extends Processor> processorClass) {
            processors.add(Objects.requireNonNull(processorClass, "processorClass"));
            return this;
        }

        /**
         * Makes the worker share the limiters of the hosts it reaches with every other worker of the JVM that shares
         * them, as the server's tasks do: a host is then pressed by all of them together as by one, and a block one
         * meets holds for all. Without it, the worker has limiters of its own.
         *
         * @return this builder
         */
        public WorkerBuilder shareHostLimits() {
            this.shareHostLimits = true;
            return this;
        }

        /**
         * What the run reads the time from, in place of the system's: the time a feed's pass starts at, which a
         * {@code carry name = started ...} line carries, and the time a crawl with {@code revisit after} counts its days
         * from. A test, or an application with a clock of its own, gives it; without one, the system's clock in UTC.
         *
         * @param given the clock
         * @return this builder
         * @throws NullPointerException if the clock is {@code null}
         */
        public WorkerBuilder clock(Clock given) {
            this.clock = Objects.requireNonNull(given, "clock");
            return this;
        }

        /**
         * Refuses origins of the application's own choosing, beside what dc refuses anyway (loopback, private and
         * metadata addresses): {@link DestinationCheck} says what is asked. None by default; a second call replaces
         * the first.
         *
         * @param check why an origin may not be reached
         * @return this builder
         */
        public WorkerBuilder destinationCheck(DestinationCheck check) {
            this.destinationCheck = Objects.requireNonNull(check, "check");
            return this;
        }

        // what resolves a host name for the guard against addresses dc must not reach (AddressGuard), in place of the
        // system's: a test's resolver, so that no test resolves a real name
        WorkerBuilder addressResolver(AddressGuard.Resolver resolver) {
            this.addressResolver = Objects.requireNonNull(resolver, "resolver");
            return this;
        }

        // what the worker's HTTP client is wrapped in: a test's, which holds the requests and responses dc made. Only
        // tests set it (through WorkerInternals); it is no extension point
        WorkerBuilder httpClient(UnaryOperator<Client> wrapper) {
            this.httpClient = Objects.requireNonNull(wrapper, "wrapper");
            return this;
        }

        /**
         * Makes {@link #build()} log the specification, as the canonical text of the model, with the values of secrets
         * masked, when the check finds no error.
         *
         * @return this builder
         */
        public WorkerBuilder printConfiguration() {
            this.printConfiguration = true;
            return this;
        }


        /**
         * Builds the worker: checks and compiles the model with the values given for its parameters
         * ({@link SpecificationCheck#of(Specification, Map)}), evaluates the defaults of the others once, fills the
         * topic with them, resolves the processors the start function reaches, and registers the services
         * (configuration, the compiled texts and queries of the specification, processors, HTTP client, certificate
         * factory, content store and committed positions, and the limiters of the hosts). The defaults are an HTTP
         * client timeout of 20 seconds, a request timeout of 15 seconds and a content store that keeps nothing.
         *
         * @return the worker
         * @throws PlanException            when the check finds an error in the model: the checks on the model, the
         *                                  limits of dc, or a text or query that does not compile; the exception
         *                                  carries the diagnostics
         * @throws UnresolvedNameException  when a processor a {@code process} step names is neither a provider's nor
         *                                  registered ({@link #processor(Class)}), or the certificate bundle the
         *                                  specification or the builder names is not among the bundles loaded
         * @throws IllegalStateException    when no specification is set
         * @throws ParameterException       when the default of a parameter cannot be evaluated, or the topic filled
         *                                  in with the values is null somewhere or is not a topic name: the message
         *                                  names the parameter or the field and shows no value, and no topic is
         *                                  opened
         */
        public Worker build() {
            services = Services.create();
            if (configurationMap == null) {
                configurationMap = new ConfigurationMap(new LinkedHashMap<>());
            }
            services.register(ConfigurationMap.class, configurationMap);
            if (model == null) {
                throw new IllegalStateException("The specification is undefined!");
            }
            int threads = ModelEngineRun.threads(configurationMap);
            TopicState committed = new TopicState();
            services.register(TopicState.class, committed);

            // the model checked, within the limits of dc, and its texts and queries compiled, by the check anyone can
            // run without a worker; one that does not pass every step does not run
            SpecificationCheck check = SpecificationCheck.of(model, parameters);
            if (printConfiguration && !check.hasErrors() && LOG.isInfoEnabled()) {
                LOG.info("Execute specification:\n{}", MaskedModel.dump(model,
                        ModelEngine.masking(configurationMap, model)));
            }
            if (check.hasErrors()) {
                throw new PlanException(check.diagnostics());
            }
            CompiledModel compiled = check.compiledModel();
            services.register(CompiledQueries.class, compiled.queries());

            services.register(ProcessorRegistry.class,
                    ProcessorRegistry.resolve(ModelEngineRun.processorNames(model), processors));

            String bundleName = sslFactoryBundleName;
            if ((sslFactoryScanDirectory != null && bundleName == null) || (businessSSLResourceSupplier != null && bundleName == null)) {
                // a model that names no certificate has no bundle, and a client without one; the next build reads
                // its own model's
                bundleName = model.certificate();
            }

            configureClient(bundleName);
            // the guard against addresses dc must not reach: a configuration it cannot read fails the build
            AddressGuard guard = AddressGuard.of(configurationMap.asMap(), addressResolver);
            if (destinationCheck != null) {
                guard = guard.limitedTo(destinationCheck::refusal);
            }

            // the values of the parameters, the defaults evaluated once; the worker's topic, or else the
            // specification's filled with them, is the topic of everything the run does (C11)
            CredentialStore credentials = CredentialStore.of(configurationMap.asMap());
            services.register(CredentialStore.class, credentials);
            Values read = Values.of(configurationMap).withSecrets(credentials);
            Map<String, Object> values = parameterValues(model, read, parameters);
            String runTopic = topicName != null ? topicName : filledTopic(model, read, values);

            boolean madeContentStore = contentStore();
            try {
                // the store's own rule decides what a topic name is
                ContentStore store = services.get(ContentStore.class);
                if (topicName == null) {
                    requireTopicName(store, runTopic);
                }
                if (previous != null) {
                    requirePrevious(store, runTopic);
                }
            } catch (RuntimeException e) {
                if (madeContentStore) {
                    services.get(ContentStore.class).close();
                }
                throw e;
            }

            // the task's settings, or the configuration's defaults. A process step gets a new processor of its name,
            // created with the worker's services; the events are given when the run starts
            if (numberOfIterations != null && numberOfIterations < 1) {
                throw new IllegalArgumentException("The limit is less than 1");
            }
            if (readAhead != null && readAhead < 0) {
                throw new IllegalArgumentException("The read-ahead is less than 0");
            }
            Map<String, String> configured = configurationMap.asMap();
            Integer limit = numberOfIterations != null ? numberOfIterations : taskNumber(configured, TASK_LIMIT, 1);
            Integer ahead = readAhead != null ? readAhead : taskNumber(configured, TASK_READ_AHEAD, 0);
            boolean logs = debug != null ? debug : taskDebug(configured);
            ModelEngine.Setup setup = new ModelEngine.Setup(model, runTopic, services.get(ContentStore.class),
                    services.get(Client.class), configurationMap, read, compiled.queries(),
                    services.get(CertificateFactory.class), credentials, values, parameters.keySet(), headers.asMap(),
                    limit == null ? null : Long.valueOf(limit), new AtomicLong(-1), ahead == null ? 0 : ahead, logs,
                    committed, processors(services), EngineEvents.NONE, limiters(), guard, previous, clock);
            return new Worker(model.id(), model.name(), workerObservers, services,
                    new ModelEngineRun(setup, threads), keepContentStoreOpenOnWorkerCompletion, madeContentStore);
        }

        /**
         * Sends the one request of a request function, of the first page of a feed, or of one entry of a crawl, to the
         * source, as a worker built from this builder would send it, and gives what the source answered ({@link Probe}): no step runs,
         * nothing is stored and no topic is opened. The builder's content store, limit, read-ahead and observers take
         * no part. The builder is used up: build no worker from it afterwards.
         *
         * @param function  the id of the function
         * @param arguments the values of the function's parameters, as a call gives them, and a feed's paging value
         *                  under its name when its start's is not wanted, or the {@code url} of a crawl's entry when the
         *                  crawl's own is not
         * @param within    how long the probe may take, its login and its wait at the host's gate included
         * @return the request sent and the answer, or the failure that kept the probe from one
         * @throws PlanException            when the check of the model finds an error
         * @throws ProbeRefusedException    when the function cannot be probed
         * @throws ParameterException       as {@link #build()}
         * @throws IllegalArgumentException if the time is not above zero
         * @throws NullPointerException     if an argument is {@code null}
         */
        public Probe.Result probe(String function, Map<String, ?> arguments, Duration within) {
            Objects.requireNonNull(function, "function");
            Objects.requireNonNull(arguments, "arguments");
            if (Objects.requireNonNull(within, "within").isZero() || within.isNegative()) {
                throw new IllegalArgumentException("The time of a probe is not above zero");
            }
            if (model == null) {
                throw new IllegalStateException("The specification is undefined!");
            }
            Probe.refuse(model, function, arguments);
            if (configurationMap == null) {
                configurationMap = new ConfigurationMap(new LinkedHashMap<>());
            }
            // one attempt: a probe that fails is the author's to send again
            configurationMap.put(HTTP_ATTEMPTS, "1");
            configurationMap.put(HTTP_RETRY_WAIT, "PT0S");
            // nothing is stored, no recrawl compares and no entry is counted
            contentStore = new DryRunStore();
            keepContentStoreOpenOnWorkerCompletion = false;
            numberOfIterations = null;
            previous = null;
            workerObservers.clear();
            return build().probe(function, new LinkedHashMap<>(arguments), within);
        }

        // the earlier topic of a recrawl: of a crawl, a topic name, and not the run's own; the message shows no name
        private void requirePrevious(ContentStore store, String runTopic) {
            if (model.functions().values().stream().noneMatch(Crawl.class::isInstance)) {
                throw new ParameterException("The setting previous is a crawl's: the specification crawls nothing",
                        null);
            }
            try {
                // the earlier crawl's page topic is read too, so it must be a topic name as well
                store.requireTopic(TopicState.pageTopic(previous));
                store.requireTopic(previous);
            } catch (IllegalArgumentException _) {
                throw new ParameterException("The setting previous is not a topic name the content store takes, and its"
                        + " page topic must be one too", null);
            }
            if (previous.equals(runTopic)) {
                throw new ParameterException("The setting previous is the run's own topic: a recrawl writes a new"
                        + " topic", null);
            }
        }

        /**
         * Checks the defaults of a task the configuration gives: {@value #TASK_LIMIT}, a whole number from 1;
         * {@value #TASK_READ_AHEAD}, a whole number from 0; and {@value #TASK_DEBUG}, {@code true} or {@code false}.
         * A key that is not set, or is blank, gives no default. A server checks them when it starts, so that a wrong
         * default fails then, not when a task is built.
         *
         * @param configuration the configuration
         * @throws IllegalArgumentException when a default is not one its key takes; the message names the key and what
         *                                  it takes, never the value
         */
        public static void requireTaskDefaults(Map<String, String> configuration) {
            taskNumber(configuration, TASK_LIMIT, 1);
            taskNumber(configuration, TASK_READ_AHEAD, 0);
            taskDebug(configuration);
        }

        // a whole number of the configuration, at least the least, or null when it is not set
        private static Integer taskNumber(Map<String, String> configuration, String key, int least) {
            String text = configuration.get(key);
            if (text == null || text.isBlank()) {
                return null;
            }
            int value;
            try {
                value = Integer.parseInt(text.strip());
            } catch (NumberFormatException _) {
                value = least - 1;
            }
            if (value < least) {
                throw new IllegalArgumentException("The configuration key " + key + " takes a whole number from "
                        + least);
            }
            return value;
        }

        // whether the configuration's default logs each response: true or false, and off when it is not set
        private static boolean taskDebug(Map<String, String> configuration) {
            String text = configuration.get(TASK_DEBUG);
            if (text == null || text.isBlank()) {
                return false;
            }
            return switch (text.strip()) {
                case "true" -> true;
                case "false" -> false;
                default -> throw new IllegalArgumentException("The configuration key " + TASK_DEBUG
                        + " takes true or false");
            };
        }

        /**
         * The values given for the parameters of a specification, read as the types of their defaults; the check of
         * the specification found every name a parameter and every value of its type.
         *
         * @param model the model of the specification
         * @param given the values, as text
         * @return the values, with their types
         */
        static Map<String, Object> typed(Specification model, Map<String, String> given) {
            Map<String, Object> typed = new LinkedHashMap<>();
            given.forEach((name, text) -> typed.put(name, ParameterValues.typed(model.parameters().get(name), text)));
            return typed;
        }

        private static Function<String, Processor> processors(Services services) {
            ProcessorRegistry registry = services.get(ProcessorRegistry.class);
            return name -> ObjectCreator.newInstance(registry.processorClass(name), services);
        }

        // the content store set, or one made from the configured content store; true when it was made here
        private boolean contentStore() {
            if (!configurationMap.contains(CONTENT_STORE)) {
                configurationMap.put(CONTENT_STORE, "rawdata");
                if (!configurationMap.contains("rawdata.client.provider")) {
                    // the rawdata client's own provider that keeps nothing
                    configurationMap.put("rawdata.client.provider", "discard");
                }
            }

            // a store made here belongs to this worker alone: every build() makes its own, and the worker closes it (C1)
            ContentStore workerContentStore = contentStore;
            boolean madeContentStore = workerContentStore == null;
            if (madeContentStore) {
                LOG.warn("ContentStore should be provided to WorkerBuilder! Creating a new instance.");
                workerContentStore = ContentStoreProvider.open(configurationMap.get(CONTENT_STORE), configurationMap.asMap());
            }
            services.register(ContentStore.class, ObservedContentStore.of(workerContentStore));
            return madeContentStore;
        }

        private void configureClient(String bundleName) {
            Client.Builder clientBuilder = Client.newClientBuilder();
            if (configurationMap.contains("data.collector.http.version")) {
                Client.Version httpVersion = Client.Version.valueOf(configurationMap.get("data.collector.http.version").toUpperCase());
                clientBuilder.version(httpVersion);
            }

            CertificateFactory sslFactory = createSslFactory();
            if (sslFactory != null) {
                services.register(CertificateFactory.class, sslFactory);
            }
            if (sslFactory != null && bundleName != null) {
                if (!sslFactory.getBundleNames().contains(bundleName)) {
                    throw new UnresolvedNameException(UnresolvedNameException.UNKNOWN_BUNDLE,
                            "Unable to resolve certificate bundle: " + bundleName);
                }
                CertificateContext certificateContext = sslFactory.getCertificateContext(bundleName);
                clientBuilder.sslContext(certificateContext.sslContext());
                clientBuilder.x509TrustManager(certificateContext.trustManager());
            }

            clientBuilder.connectTimeout(Settings.connectTimeout(configurationMap));
            Client client = clientBuilder.build();
            if (configurationMap.contains(HTTP_HOST_MAPPING)) {
                client = HostMappingClient.of(client, configurationMap.get(HTTP_HOST_MAPPING));
            }
            LOG.info("Configured HttpClient version: {}", client.version());
            services.register(Client.class, ObservedClient.of(httpClient.apply(client)));
        }

        // the limiters of the hosts: the JVM's, shared with every worker that shares them, or the worker's own
        private HostLimiters limiters() {
            HostLimiters limiters = shareHostLimits ? HostLimiters.shared() : new HostLimiters();
            services.register(HostLimiters.class, limiters);
            return limiters;
        }

        private CertificateFactory createSslFactory() {
            if (sslFactoryScanDirectory != null) {
                // the bundles of the folder, each with its secret.properties; a supplier of a bundle is not asked then
                return CertificateFactory.scanAndCreate(sslFactoryScanDirectory);
            }
            if (businessSSLResourceSupplier == null) {
                return null;
            }
            // the supplier make requests to Google Secret Manager
            return CertificateFactory.create(businessSSLResourceSupplier.get());
        }
    }
}
