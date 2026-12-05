package io.descoped.dc.core.executor;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.ModelDump;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.Termination;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.node.NodeWalker;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.api.security.BusinessSSLResource;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.api.services.ObjectCreator;
import io.descoped.dc.api.services.Services;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.core.content.ObservedContentStore;
import io.descoped.dc.core.compile.CompiledModel;
import io.descoped.dc.core.compile.CompiledPlan;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.ModelEngine;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.handler.ParallelHandler;
import io.descoped.dc.core.http.HostMappingClient;
import io.descoped.dc.core.http.ObservedClient;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.util.OwnThread;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Runs one specification: runs its start function on an engine, publishes to the content store, reports to the engine
 * observers and tells the worker observers when it starts and finishes. Made with {@link #newBuilder()}.
 * <p>
 * The worker does everything around a run itself, on both engines and in the same order: it tells its observers that
 * it starts, opens its topics, reads what an earlier run committed, runs the engine, tells the engine observers how
 * the run ended, closes its client, discards what a failed run buffered, closes its topics and a store it made, and
 * tells its observers that it finished. The engine is today's, which runs the nodes of the plan with the worker's
 * execution context on a thread pool, or, for a worker built from a model when the development switch
 * {@code dc.engine} is {@code model}, the engine that runs the model, built from the model and plain values alone.
 */
public class Worker {

    private static final Logger LOG = LoggerFactory.getLogger(Worker.class);
    private static final String HTTP_CLIENT_TIMEOUT_SECONDS = "data.collector.http.client.timeout.seconds";
    private static final String HTTP_REQUEST_TIMEOUT_SECONDS = "data.collector.http.request.timeout.seconds";
    private static final String CONTENT_STREAM_CONNECTOR = "content.stream.connector";
    private static final String HTTP_HOST_MAPPING = "data.collector.http.hostMapping";
    private static final String GLOBAL_TOPIC = "global.topic";
    private final UUID workerId;
    private final String specificationId;
    private final String name;
    private final List<WorkerObserver> workerObservers;
    // today's engine: the context every node runs with. The engine that runs the model does not read it: it is the
    // context that context() and the observers' WorkerObservable give, with the services both engines have
    private final ExecutionContext context;
    // the services of the worker, which the builder registered
    private final Services services;
    // what the run needs of the engine it runs on
    private final EngineRun engine;
    private final boolean keepContentStoreOpenOnWorkerCompletion;
    // the worker made its content store, so it closes it when it ends (C1)
    private final boolean closeContentStoreOnWorkerCompletion;
    // the page topic whose producer the worker opened, or null (C2)
    private String pageTopic;

    // a worker with a new id, made by the builder. The observers are told when the worker starts and finishes; the
    // engine observers first when it starts, and last when it finishes. closeContentStoreOnWorkerCompletion: the
    // builder made the content store, and nobody else holds it
    private Worker(String specificationId, String name, List<WorkerObserver> workerObservers, ExecutionContext context,
                   Services services, EngineRun engine, boolean keepContentStoreOpenOnWorkerCompletion,
                   boolean closeContentStoreOnWorkerCompletion) {
        this.specificationId = specificationId;
        this.name = name;
        this.workerObservers = withEngineObservers(name, workerObservers);
        this.workerId = TimeOrderedIds.generate();
        this.context = context;
        this.services = services;
        this.engine = engine;
        this.keepContentStoreOpenOnWorkerCompletion = keepContentStoreOpenOnWorkerCompletion;
        this.closeContentStoreOnWorkerCompletion = closeContentStoreOnWorkerCompletion;
        // every context of the run tells its worker, so that the events of its nodes and positions carry its id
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
        return context.state(GLOBAL_TOPIC);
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

    /**
     * The worker's execution context: on today's engine the context the run's nodes run with; for a worker on the
     * engine that runs the model, a context with the services both engines have (the configuration, the content
     * store, the HTTP client, the certificates, the processors, the compiled texts and queries and the committed
     * positions) and the builder's variables and state, which the engine does not read. The worker's services are
     * read through {@link #services()}, on both engines.
     *
     * @return the context
     */
    public ExecutionContext context() {
        return context;
    }

    /**
     * The worker's services, which the builder registered. Both engines have the configuration, the content store,
     * the HTTP client, the certificate factory when certificates are scanned, the processors
     * ({@link ProcessorRegistry}), the compiled texts and queries of the specification, the committed positions and
     * the event that names the worker.
     * Today's engine also has its thread pool, its tasks, its termination flag, the counters of its parallel handler,
     * its reordering and the run value of its nodes; the engine that runs the model has none of them.
     *
     * @return the services
     */
    public Services services() {
        return services;
    }

    // the producers of the worker's topic, and of its page topic when a paginate adds page content
    private void openTopics() {
        String topic = engine.topic();
        ContentStore contentStore = engine.contentStore();
        if (topic == null || contentStore == null || contentStore.isClosed()) {
            return;
        }
        contentStore.contentStream().producer(topic);
        if (engine.keepsPages()) {
            pageTopic = topic + "-pages";
            contentStore.contentStream().producer(pageTopic);
        }
    }

    /*
     * Aimed at test case scenarios where you want to execute subsequent runs
     */

    /**
     * Removes the iteration limit and resets the iteration count of the parallel handler, so that the worker can run
     * again. A worker that made its own content store closes it at the end of a run, so it can run again only with
     * {@link WorkerBuilder#keepContentStoreOpenOnWorkerCompletion(boolean)} set; otherwise build a new worker.
     */
    public void resetMaxNumberOfIterations() {
        engine.resetLimit();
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
        WorkerObservable workerObservable = new WorkerObservable(workerId, specificationId, context);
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
     * Runs the worker on the calling thread: tells the observers it starts, evaluates the specification's variables
     * into the context ({@link SpecificationRun#evaluateVariables(ExecutionContext)}; a failure fails the run before
     * any request), executes the start node, waits for the tasks it left running ({@link WorkerTasks}; the first that
     * failed fails the worker), closes the topic
     * (unless the content store is kept open) and shuts the thread pool down. Before that it tells the engine
     * observers the outcome ({@link WorkerStatus#CANCELED} when terminated, {@link WorkerStatus#FAILED} on another
     * failure); last it tells the observers, in reverse order, that it finished. A failure is rethrown, a checked exception wrapped in a
     * {@link WorkerException}. A worker built from a model runs on the engine that runs the model when the development
     * switch {@code dc.engine} is {@code model}: that engine evaluates the variables and runs the start function in
     * place of the start node and its tasks, and has no thread pool to shut down.
     *
     * @return the output context of the start node; empty on the engine that runs the model
     */
    public ExecutionContext run() {
        // the observers whose start returned: each is told once that the run ended, also when a later one threw
        List<WorkerObserver> startedObservers = new ArrayList<>();
        AtomicBoolean finishWorkerObserverIsFired = new AtomicBoolean(false);
        AtomicBoolean threadPoolIsTerminated = new AtomicBoolean(false);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            if (!workerObservers.isEmpty()) {
                if (LOG.isDebugEnabled()) LOG.debug("[{}] Fire observer onStart", workerId);
                WorkerObservable workerObservable = new WorkerObservable(workerId, specificationId, context);
                for (WorkerObserver workerObserver : workerObservers) {
                    workerObserver.start(workerObservable);
                    startedObservers.add(workerObserver);
                }
            }

            if (LOG.isDebugEnabled()) LOG.debug("[{}] Run starts", workerId);
            engine.runStarted(workerEvent());

            // rawdata-client 3.2 (G1): a topic's last message is exact once a producer of it exists, also after a crash,
            // so the producers are opened before the worker or the specification's expressions read what is committed
            openTopics();

            // what an earlier run of the topic committed is never written again (#71)
            CommittedPositions committed = engine.committed();
            if (committed != null) {
                committed.read(engine.contentStore(), engine.topic());
            }

            if (LOG.isDebugEnabled()) LOG.debug("[{}] Before execute worker node", workerId);

            // =============================================================================================
            // Execute start node: on today's engine, or on the engine that runs the model (dc.engine)
            //
            ExecutionContext output = engine.execute();
            //
            // =============================================================================================

            if (LOG.isDebugEnabled()) LOG.debug("[{}] After execute worker node", workerId);

            if (LOG.isDebugEnabled()) LOG.debug("[{}] Normal shutdown of thread-pool", workerId);
            engine.shutDown();
            threadPoolIsTerminated.set(true);

            return output;

        } catch (RuntimeException | Error e) {
            if (LOG.isDebugEnabled()) LOG.debug("[{}] Worker RuntimeException or Error occurred!", workerId);
            failure.set(e);
            throw e;
        } catch (Exception e) {
            if (LOG.isDebugEnabled()) LOG.debug("[{}] Worker Exception occurred!", workerId);
            failure.set(e);
            throw new WorkerException(e);
        } finally {
            WorkerStatus workerStatus = null;
            try {
                if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally update WorkerStatus", workerId);
                if (failure.get() == null) {
                    workerStatus = WorkerStatus.COMPLETED;
                } else if (failure.get() instanceof TerminationException || failure.get().getCause() instanceof TerminationException) {
                    workerStatus = WorkerStatus.CANCELED;
                } else {
                    workerStatus = WorkerStatus.FAILED;
                }

                // before the pool is shut down and the topics closed, so that the health monitor takes its thread
                // dump of a failed run while the pool still runs, and has the outcome before the worker observers
                EngineObservers.instance().runEnded(workerEvent(), workerStatus.name(), Instant.now(), failure.get());

                if (!threadPoolIsTerminated.get()) {
                    if (LOG.isDebugEnabled())
                        LOG.debug("[{}] Finally terminate thread-pool if worker exception occurred!", workerId);
                    engine.shutDown();
                    threadPoolIsTerminated.set(true);
                }

                closeClient(failure);

                ContentStore contentStore = engine.contentStore();
                // content this run buffered and did not publish is never published by a later run (#72): after the
                // pool is terminated, so no entry of this run buffers more, and before onFinish, so a run the
                // observers start next is not touched
                String topic = engine.topic();
                if (topic != null && contentStore != null && !contentStore.isClosed()) {
                    contentStore.discard(topic);
                }
                // the topics are closed once, after the pool and the discard; a store the worker made is closed too, so
                // a later worker on the same topic is not refused as a second writer (C1, C2)
                if (!keepContentStoreOpenOnWorkerCompletion && contentStore != null && !contentStore.isClosed()) {
                    if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally close topics", workerId);
                    // each close runs even when the one before it fails, so a store the worker made always releases
                    // its writer lock; the first failure is reported by the catch below
                    try {
                        if (topic != null) {
                            contentStore.closeTopic(topic);
                        }
                    } finally {
                        try {
                            if (pageTopic != null) {
                                contentStore.closeTopic(pageTopic);
                            }
                        } finally {
                            if (closeContentStoreOnWorkerCompletion) {
                                if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally close the content store the worker made", workerId);
                                contentStore.close();
                            }
                        }
                    }
                }

                if (finishWorkerObserverIsFired.compareAndSet(false, true)) {
                    if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally fire observer onFinish", workerId);
                    finishObservers(startedObservers, workerStatus, failure);
                }

            } catch (Exception e) {
                if (LOG.isDebugEnabled()) LOG.debug("Finally exception occurred!");
                if (failure.get() != null) {
                    if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally exception occurred addSuppressed", workerId);
                    failure.get().addSuppressed(e);
                } else {
                    if (LOG.isDebugEnabled()) LOG.debug("[{}] Finally setFailure exception occurred", workerId);
                    failure.set(e);
                }

                if (finishWorkerObserverIsFired.compareAndSet(false, true)) {
                    finishObservers(startedObservers, workerStatus, failure);
                }
            }

            Throwable throwable = failure.get();
            if (throwable instanceof RuntimeException) {
                throw (RuntimeException) throwable;
            } else if (throwable instanceof Error) {
                throw (Error) throwable;
            } else if (throwable instanceof Exception) {
                throw new WorkerException(throwable);
            }
        }
    }

    /**
     * Runs the worker on a thread of its own, named {@code dc-worker-<worker id>}: never in the JVM's common pool,
     * whose one thread on a machine with one or two processors a run would hold for as long as it lasts.
     *
     * @return the future output context of the start node
     */
    public CompletableFuture<ExecutionContext> runAsync() {
        return CompletableFuture
                .supplyAsync(this::run, OwnThread.named("dc-worker-" + workerId))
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
     * Asks the worker to stop: today's engine through its {@code Termination} service, the engine that runs the model
     * directly; a stop before the run starts stops it at once.
     */
    public void terminate() {
        engine.stop();
    }

    /**
     * Builds a {@link Worker} from a specification and its configuration, content store, headers, state and
     * certificates.
     */
    public static class WorkerBuilder {

        private static final Logger LOG = LoggerFactory.getLogger(WorkerBuilder.class);
        boolean printConfiguration;
        private Specification specification;
        private io.descoped.dc.api.model.Specification model;
        private ConfigurationMap configurationMap;
        private final Headers headers = new Headers();
        private final Services services = Services.create();
        // shared by every context of the worker, on every thread of its pool (#46)
        private final Map<Object, Object> globalState = Collections.synchronizedMap(new LinkedHashMap<>());
        private final Map<String, Object> variables = new LinkedHashMap<>();
        private final Map<Object, Object> state = new LinkedHashMap<>();
        private Path sslFactoryScanDirectory;
        private String sslFactoryBundleName;
        private String topicName;
        private final List<WorkerObserver> workerObservers = new ArrayList<>();
        private ContentStore contentStore;
        private boolean keepContentStoreOpenOnWorkerCompletion;
        private Supplier<? extends BusinessSSLResource> businessSSLResourceSupplier;
        private final Set<Class<? extends Processor>> processors = new LinkedHashSet<>();

        /**
         * Creates an empty builder.
         */
        public WorkerBuilder() {
            // the state is in the fields
        }

        /**
         * Sets the specification to run. A built specification is immutable: the worker never writes to it, so one
         * specification can be given to any number of workers, also at once.
         *
         * @param specification the specification
         * @return this builder
         */
        public WorkerBuilder specification(Specification specification) {
            this.specification = specification;
            this.model = null;
            return this;
        }

        /**
         * Sets the model of the specification to run. {@link #build()} checks it and lowers it to the engine's nodes
         * ({@link SpecificationCheck#of(io.descoped.dc.api.model.Specification)}) before it compiles them, and refuses
         * a model the checks or the lowering find an error in as it refuses nodes that do not compile. A model cannot
         * be changed, so one model can be given to any number of workers, also at once. The worker runs it on today's
         * engine, or on the engine that runs the model when the development switch {@code dc.engine} is {@code model};
         * then {@link #build()} compiles the model without lowering it, and makes no node. A worker built from nodes
         * always runs today's engine.
         *
         * @param model the model of the specification
         * @return this builder
         */
        public WorkerBuilder specification(io.descoped.dc.api.model.Specification model) {
            this.model = model;
            this.specification = null;
            return this;
        }

        /**
         * Builds the specification and sets it to run, as {@link #specification(Specification)} does.
         *
         * @param specificationBuilder the specification's builder
         * @return this builder
         * @throws IllegalStateException if the specification cannot be built (see {@link SpecificationBuilder#end()})
         */
        public WorkerBuilder specification(SpecificationBuilder specificationBuilder) {
            return specification(specificationBuilder.end());
        }

        /**
         * The specification to run, as nodes.
         *
         * @return the specification, or {@code null} when none is set or a model is set
         */
        public Specification getSpecification() {
            return specification;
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
         * Sets a variable of the execution context. It is a value: it is used as it is and never evaluated, a text that
         * holds <code>${...}</code> too, and it wins over the specification's variable of the same name for the whole
         * run, which is then not evaluated.
         *
         * @param name  the variable's name
         * @param value the variable's value
         * @return this builder
         */
        public WorkerBuilder variable(String name, Object value) {
            variables.put(name, value);
            return this;
        }

        /**
         * Puts a value into the execution context's global state.
         *
         * @param name  the key
         * @param value the value
         * @return this builder
         */
        public WorkerBuilder globalState(Object name, Object value) {
            globalState.put(name, value);
            return this;
        }

        /**
         * Puts a value into the execution context's state.
         *
         * @param name  the key
         * @param value the value
         * @return this builder
         */
        public WorkerBuilder state(Object name, Object value) {
            state.put(name, value);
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
         * Sets the content store; when none is set, each {@link #build()} makes one from the configured connector. The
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
         * Ends the stream early: the count adds one for each page and one for each entry fanned out, and once it has
         * reached the limit, the stream ends before the next entry. The page it ends in is not committed, so a later run
         * writes the rest of it. Meant for tests.
         *
         * @param numberOfIterations the limit of the count
         * @return this builder
         */
        public WorkerBuilder stopAtNumberOfIterations(Integer numberOfIterations) {
            state.put(ParallelHandler.MAX_NUMBER_OF_ITERATIONS, numberOfIterations);
            return this;
        }

        /**
         * Registers a processor's class, under its qualified name, for a specification built in Java with
         * {@code Builders.process(Class)} from a class that no {@link io.descoped.dc.api.ProcessorProvider} registers.
         * The run finds such a class only when it is registered here. A class that a provider registers is found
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
         * Makes {@link #build()} log the specification, as its model dump ({@link ModelDump}); on the engine that runs
         * the model, as the canonical text of the model, with the same values masked.
         *
         * @return this builder
         */
        public WorkerBuilder printConfiguration() {
            this.printConfiguration = true;
            return this;
        }


        /**
         * Builds the worker: registers the services (configuration, termination, reordering, thread pool, the compiled
         * texts and queries of the specification, HTTP client, certificate factory and content store) and creates the
         * execution context. The defaults are an HTTP client timeout of 20 seconds, a request timeout of 15 seconds and the
         * {@code discarding} connector. For a model when the development switch {@code dc.engine} is {@code model}, the
         * worker runs on the engine that runs the model: the model is checked and compiled with no lowering
         * ({@link SpecificationCheck#of(io.descoped.dc.api.model.Specification)}), and no node, plan, thread pool or
         * task of today's engine is made; the refusals are the same, with the same messages.
         *
         * @return the worker
         * @throws PlanException           when the specification does not compile ({@link SpecificationCheck}:
         *                                  first {@link Plans#compile(Specification)}, then core's compile of the
         *                                  plan): it has no start function, an {@code Execute} names no function,
         *                                  functions execute each other in a cycle, a text of it holds an
         *                                  expression that is not valid, or a query of it does not compile, holds a
         *                                  <code>${</code> or has a binding no variable of the run reaches; the
         *                                  exception carries the diagnostics of both. For a model, also when the
         *                                  checks on the model or its lowering find an error; the exception then
         *                                  carries their diagnostics first
         * @throws UnresolvedNameException  when a processor a {@code Process} node names is neither a provider's nor
         *                                  registered ({@link #processor(Class)}), or the certificate bundle the
         *                                  specification or the builder names is not among the bundles loaded
         * @throws IllegalStateException    when no specification is set, a certificate source is set for a
         *                                  specification built from nodes that has no security configuration while
         *                                  the builder names no bundle (a model always has one, and a model that
         *                                  names no certificate is built with a client without one), no topic is
         *                                  set, or the development switch names another engine
         */
        public Worker build() {
            if (configurationMap == null) {
                configurationMap = new ConfigurationMap(new LinkedHashMap<>());
            }
            services.register(ConfigurationMap.class, configurationMap);
            if (model != null && EngineSwitch.runsTheModel()) {
                return buildOnTheModel();
            }

            services.register(Termination.class, Termination.create());
            services.register(WorkerTasks.class, new WorkerTasks());
            services.register(CommittedPositions.class, new CommittedPositions());
            services.register(ParallelHandler.Counters.class, new ParallelHandler.Counters());
            services.register(BufferedReordering.class, new BufferedReordering<String>());
            services.register(FixedThreadPool.class, FixedThreadPool.newInstance(
                    configurationMap.contains("data.collector.worker.threads") ? Integer.parseInt(configurationMap.get("data.collector.worker.threads")) : -1)
            );

            if (specification == null && model == null) {
                throw new IllegalStateException("The specification is undefined!");
            }
            // a model checked and lowered to nodes, the nodes expanded from their start function, then compiled for the
            // run, by the check anyone can run without a worker; one that does not pass every step does not run
            SpecificationCheck check = model == null ? SpecificationCheck.of(specification) : SpecificationCheck.of(model);
            Specification nodes = check.specification();
            if (printConfiguration && nodes != null && LOG.isInfoEnabled()) {
                LOG.info("Execute specification:\n{}", ModelDump.dump(nodes, Masking.of(configurationMap)));
            }
            if (check.hasErrors()) {
                throw new PlanException(check.diagnostics());
            }
            Plan plan = check.plan();
            CompiledPlan compiled = check.compiled();
            // every text the plan evaluates, and its jq queries and regular expressions, compiled once for the run
            services.register(CompiledTexts.class, compiled.texts());
            services.register(CompiledQueries.class, compiled.queries());

            services.register(ProcessorRegistry.class, ProcessorRegistry.resolve(processorNames(nodes), processors));

            if ((sslFactoryScanDirectory != null && sslFactoryBundleName == null) || (businessSSLResourceSupplier != null && sslFactoryBundleName == null)) {
                Security nodeSecurityConfig = nodes.security();
                if (nodeSecurityConfig == null) {
                    throw new IllegalStateException("Found CertificateFactory, but now bundleName is defined in neither Worker or FlowBuilder");
                }
                sslFactoryBundleName = nodeSecurityConfig.sslBundleName();
            }

            timeouts();

            configureClient();

            // the worker's topic, or else the specification's, is the topic of everything the run does (C11)
            String runTopic = topicName != null ? topicName : nodes.flowContext().topic();
            globalState.put(GLOBAL_TOPIC, runTopic);
            SpecificationRun run = SpecificationRun.of(nodes, runTopic, variables);
            services.register(SpecificationRun.class, run);

            boolean madeContentStore = contentStore();
            ExecutionContext executionContext = context();

            return new Worker(nodes.id(), nodes.name(), workerObservers, executionContext, services,
                    new NodeEngineRun(plan, run, executionContext), keepContentStoreOpenOnWorkerCompletion,
                    madeContentStore);
        }

        // a worker on the engine that runs the model, built from the model and plain values: the steps of build() in
        // the same order, with no node, plan, thread pool or task of today's engine. The number of threads is read
        // first, as today's engine reads it when it makes its pool
        private Worker buildOnTheModel() {
            int threads = ModelEngineRun.threads(configurationMap);
            CommittedPositions committed = new CommittedPositions();
            services.register(CommittedPositions.class, committed);

            // the model checked, within the limits of dc, and its texts and queries compiled, by the check anyone can
            // run without a worker; one that does not pass every step does not run
            SpecificationCheck check = SpecificationCheck.of(model);
            if (printConfiguration && !check.hasErrors() && LOG.isInfoEnabled()) {
                LOG.info("Execute specification:\n{}", MaskedModel.dump(model, Masking.of(configurationMap)));
            }
            if (check.hasErrors()) {
                throw new PlanException(check.diagnostics());
            }
            CompiledModel compiled = check.compiledModel();
            services.register(CompiledTexts.class, compiled.texts());
            services.register(CompiledQueries.class, compiled.queries());

            services.register(ProcessorRegistry.class,
                    ProcessorRegistry.resolve(ModelEngineRun.processorNames(model), processors));

            if ((sslFactoryScanDirectory != null && sslFactoryBundleName == null) || (businessSSLResourceSupplier != null && sslFactoryBundleName == null)) {
                // a model that names no certificate has no bundle, and a client without one, as on today's engine,
                // where the lowering gives every model a security configuration
                sslFactoryBundleName = model.certificate();
            }

            timeouts();

            configureClient();

            String runTopic = topicName != null ? topicName : model.topic();
            globalState.put(GLOBAL_TOPIC, runTopic);

            boolean madeContentStore = contentStore();
            ExecutionContext executionContext = context();

            // the worker's entry limit wins over the specification's. A process step gets a new processor of its name,
            // created with the worker's services as today's engine creates it; the events are given when the run starts
            Object workerLimit = state.get(ParallelHandler.MAX_NUMBER_OF_ITERATIONS);
            ModelEngine.Setup setup = new ModelEngine.Setup(model, runTopic, services.get(ContentStore.class),
                    services.get(Client.class), configurationMap, compiled.texts(), compiled.queries(),
                    services.get(CertificateFactory.class), variables, headers.asMap(),
                    workerLimit == null ? null : Long.valueOf(workerLimit.toString()), new AtomicLong(-1), committed,
                    processors(services), EngineEvents.NONE);
            return new Worker(model.id(), model.name(), workerObservers, executionContext, services,
                    new ModelEngineRun(setup, threads), keepContentStoreOpenOnWorkerCompletion, madeContentStore);
        }

        private static Function<String, Processor> processors(Services services) {
            ProcessorRegistry registry = services.get(ProcessorRegistry.class);
            return name -> ObjectCreator.newInstance(registry.processorClass(name), services);
        }

        private void timeouts() {
            if (!configurationMap.contains(HTTP_CLIENT_TIMEOUT_SECONDS)) {
                configurationMap.put(HTTP_CLIENT_TIMEOUT_SECONDS, "20");
            }

            if (!configurationMap.contains(HTTP_REQUEST_TIMEOUT_SECONDS)) {
                configurationMap.put(HTTP_REQUEST_TIMEOUT_SECONDS, "15");
            }
        }

        // the content store set, or one made from the configured connector; true when it was made here
        private boolean contentStore() {
            if (!configurationMap.contains(CONTENT_STREAM_CONNECTOR)) {
                configurationMap.put(CONTENT_STREAM_CONNECTOR, "discarding");
            }

            // a store made here belongs to this worker alone: every build() makes its own, and the worker closes it (C1)
            ContentStore workerContentStore = contentStore;
            boolean madeContentStore = workerContentStore == null;
            if (madeContentStore) {
                LOG.warn("ContentStore should be provided to WorkerBuilder! Creating a new instance.");
                workerContentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, configurationMap.get(CONTENT_STREAM_CONNECTOR), configurationMap.asMap());
            }
            services.register(ContentStore.class, ObservedContentStore.of(workerContentStore));
            return madeContentStore;
        }

        // the worker's execution context, with the worker's headers in its global state
        private ExecutionContext context() {
            if (!headers.asMap().isEmpty()) {
                globalState(Headers.class, headers);
            }

            // a copy: the run lays the specification's evaluated variables into the context, never into the builder
            return new ExecutionContext.Builder()
                    .services(services)
                    .variables(new LinkedHashMap<>(variables))
                    .globalState(globalState)
                    .state(state)
                    .build();
        }

        // the names the Process nodes the start function reaches give; a Process in a function nothing reaches never
        // runs, and its name is not resolved
        private static Set<String> processorNames(Specification specification) {
            Set<String> names = new LinkedHashSet<>();
            NodeWalker.walk(specification, node -> {
                if (node instanceof Process(String processor, _)) {
                    names.add(processor);
                }
            });
            return names;
        }

        private void configureClient() {
            Client.Builder clientBuilder = Client.newClientBuilder();
            if (configurationMap.contains("data.collector.http.version")) {
                Client.Version httpVersion = Client.Version.valueOf(configurationMap.get("data.collector.http.version").toUpperCase());
                clientBuilder.version(httpVersion);
            }
            if (configurationMap.contains("data.collector.http.followRedirects")) {
                Client.Redirect redirectPolicy = Client.Redirect.valueOf(configurationMap.get("data.collector.http.followRedirects").toUpperCase());
                clientBuilder.followRedirects(redirectPolicy);
            }

            CertificateFactory sslFactory = createSslFactory();
            if (sslFactory != null) {
                services.register(CertificateFactory.class, sslFactory);
            }
            if (sslFactory != null && sslFactoryBundleName != null) {
                if (!sslFactory.getBundleNames().contains(sslFactoryBundleName)) {
                    throw new UnresolvedNameException(UnresolvedNameException.UNKNOWN_BUNDLE,
                            "Unable to resolve certificate bundle: " + sslFactoryBundleName);
                }
                CertificateContext certificateContext = sslFactory.getCertificateContext(sslFactoryBundleName);
                clientBuilder.sslContext(certificateContext.sslContext());
                clientBuilder.x509TrustManager(certificateContext.trustManager());
            }

            clientBuilder.connectTimeout(Duration.ofSeconds(Long.parseLong(configurationMap.get(HTTP_CLIENT_TIMEOUT_SECONDS))));
            Client client = clientBuilder.build();
            if (configurationMap.contains(HTTP_HOST_MAPPING)) {
                client = HostMappingClient.of(client, configurationMap.get(HTTP_HOST_MAPPING));
            }
            LOG.info("Configured HttpClient version: {}", client.version());
            services.register(Client.class, ObservedClient.of(client));
        }

        private CertificateFactory createSslFactory() {
            if (sslFactoryScanDirectory != null) {
                // TODO use businessSSLResourceSupplier and implement load ssl bundle secret.properties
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
