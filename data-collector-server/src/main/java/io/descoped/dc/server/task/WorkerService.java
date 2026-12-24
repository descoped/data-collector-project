package io.descoped.dc.server.task;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.ParameterException;
import io.descoped.dc.core.executor.UnresolvedNameException;
import io.descoped.dc.core.executor.Probe;
import io.descoped.dc.core.executor.ProbeRefusedException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObservable;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.http.HeaderDefaults;
import io.descoped.dc.core.health.HealthWorkerHistoryResource;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.server.ServerStop;
import io.descoped.dc.server.base.health.HealthResourceFactory;
import io.descoped.dc.server.base.spi.Service;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.content.TopicClaims;
import io.descoped.dc.server.specification.RefusedSpecificationException;
import io.descoped.dc.server.ssl.BusinessSSLResourceComponent;
import io.descoped.dc.server.ssl.BusinessSSLResourceSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Runs specifications as workers, one at a time for each specification id.
 */
public class WorkerService implements Service {

    private static final String CERTS_DIRECTORY = "data.collector.certs.directory";

    private static final Logger LOG = LoggerFactory.getLogger(WorkerService.class);

    // how long stop() waits for the workers it cancels

    private final DynamicConfiguration configuration;
    private final Duration stopTimeout;
    private final HealthResourceFactory healthResourceFactory;
    private final WorkManager workManager = new WorkManager();
    private final Lock createLock = new ReentrantLock();
    // the topics of the tasks started since the server started
    private final Set<String> startedTopics = ConcurrentHashMap.newKeySet();
    private final BusinessSSLResourceComponent businessSSLResourceComponent;
    private final boolean printSpecification;
    private final WorkerObserver workerObserver;
    private final Consumer<WorkerLifecycleCallback> workerLifecycleCallback;
    private final ContentStore contentStore;
    private final TopicClaims topicClaims;

    /**
     * Creates the service; each specification is logged as its model dump when
     * {@code data.collector.print-specification} is set.
     *
     * @param configuration the configuration
     * @param healthResourceFactory        the health resources
     * @param businessSSLResourceComponent the business certificate resource
     * @param contentStoreComponent        the content store
     */
    public WorkerService(DynamicConfiguration configuration,
                         HealthResourceFactory healthResourceFactory,
                         BusinessSSLResourceComponent businessSSLResourceComponent,
                         ContentStoreComponent contentStoreComponent) {
        this(configuration, healthResourceFactory, businessSSLResourceComponent, contentStoreComponent,
                Boolean.parseBoolean(configuration.find("data.collector.print-specification").orElse(null)), null);
    }

    /**
     * Creates the service.
     *
     * @param configuration                the configuration
     * @param healthResourceFactory        the health resources
     * @param businessSSLResourceComponent the business certificate resource
     * @param contentStoreComponent        the content store
     * @param printSpecification           whether each specification is logged as its model dump
     * @param workerLifecycleCallback      called around each worker's start and finish, or {@code null}
     * @throws IllegalArgumentException when the stop timeout, a default of a task
     *                                  ({@link Worker.WorkerBuilder#requireTaskDefaults}), or the contact or the
     *                                  languages of dc's requests ({@link HeaderDefaults#of}) is not one its key takes
     */
    public WorkerService(DynamicConfiguration configuration,
                         HealthResourceFactory healthResourceFactory,
                         BusinessSSLResourceComponent businessSSLResourceComponent,
                         ContentStoreComponent contentStoreComponent,
                         boolean printSpecification,
                         Consumer<WorkerLifecycleCallback> workerLifecycleCallback) {
        this.configuration = configuration;
        this.stopTimeout = ServerStop.timeout(configuration);
        Worker.WorkerBuilder.requireTaskDefaults(configuration.asMap());
        // checked as each task checks them, so that a wrong value fails the start of the server
        HeaderDefaults.of(configuration.asMap());
        this.healthResourceFactory = healthResourceFactory;
        this.businessSSLResourceComponent = businessSSLResourceComponent;
        this.printSpecification = printSpecification;
        this.workerLifecycleCallback = workerLifecycleCallback;
        this.workerObserver = new WorkerObserver(this::onWorkerStart, this::onWorkerFinish);
        this.contentStore = contentStoreComponent.getDelegate();
        this.topicClaims = contentStoreComponent.topicClaims();
    }

    void onWorkerStart(WorkerObservable observable) {
        Optional<Consumer<WorkerLifecycleCallback>> workerLifecycleConsumer = Optional.ofNullable(this.workerLifecycleCallback);
        AtomicReference<WorkerStatus> workerStatus = new AtomicReference<>(WorkerStatus.RUNNING);

        workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_BEFORE_TRY_LOCK, workManager, observable, workerStatus.get())));
        workManager.lock(observable.specificationId());
        workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_AFTER_TRY_LOCK, workManager, observable, workerStatus.get())));
        try {
            LOG.info("Start worker: {}", observable.workerId());
            // the worker's monitor hears the worker's events until it finishes; the content stream section is the
            // shared store's own monitor
            HealthWorkerResource healthWorkerResource = new HealthWorkerResource(observable.workerId(),
                    contentStore == null ? null : contentStore.monitor());
            healthResourceFactory.addHealthResource(observable.workerId(), healthWorkerResource);
            EngineObservers.instance().add(healthWorkerResource.getMonitor());
            workerStatus.set(healthWorkerResource.getMonitor().status());
        } finally {
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_BEFORE_UNLOCK, workManager, observable, workerStatus.get())));
            workManager.unlock(observable.specificationId());
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_AFTER_UNLOCK, workManager, observable, workerStatus.get())));
        }
    }

    void onWorkerFinish(WorkerObservable observable, WorkerStatus status) {
        Optional<Consumer<WorkerLifecycleCallback>> workerLifecycleConsumer = Optional.ofNullable(this.workerLifecycleCallback);

        // first, so that the monitor does not stay with the engine's observers when a step below throws; the worker's
        // pool has stopped, so no event of the worker is still to come
        HealthWorkerResource healthWorkerResource = healthResourceFactory.getHealthResource(observable.workerId());
        if (healthWorkerResource != null) {
            EngineObservers.instance().remove(healthWorkerResource.getMonitor());
        }

        workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_BEFORE_TRY_LOCK, workManager, observable, status)));
        workManager.lock(observable.specificationId());
        workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_AFTER_TRY_LOCK, workManager, observable, status)));
        try {
            if (status == WorkerStatus.COMPLETED) {
                LOG.info("Completed worker: [{}] {}", status, observable.workerId());
            } else {
                LOG.error("Completed worker: [{}] {}", status, observable.workerId());
            }
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_BEFORE_REMOVE_WORKER, workManager, observable, status)));
            WorkManager.JobId jobId = workManager.get(observable.workerId());
            workManager.remove(observable.workerId());
            topicClaims.release(jobId.topics);
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_AFTER_REMOVE_WORKER, workManager, observable, status)));

            healthResourceFactory.removeHealthResource(observable.workerId());
            healthResourceFactory.getHealthResource(HealthWorkerHistoryResource.class).add(healthWorkerResource);
        } finally {
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_BEFORE_UNLOCK, workManager, observable, status)));
            workManager.unlock(observable.specificationId());
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_AFTER_UNLOCK, workManager, observable, status)));
        }
    }

    /**
     * Starts a worker for the model of a specification, unless a running one writes to its topic, which the values of
     * the specification's parameters fill in: the same specification may run for two topics at once.
     *
     * @param specification the model of the specification
     * @param settings      how the task runs: its entry limit, read-ahead and debug, each the configuration's default
     *                      when it is not given, the earlier topic of a recrawl, and the values of the specification's
     *                      parameters
     * @return the worker's id, or {@code null} if the task was rejected: a running task writes to the topic, or to the
     *         earlier topic, or is a recrawl that compares with one of them, and nothing is built
     * @throws RefusedSpecificationException when the specification cannot run: the checks on the model, the limits of
     *                                       dc or the compile of its texts and queries find an error, or it names a processor or a certificate
     *                                       bundle the server does not have; then no worker is built and no topic is
     *                                       opened
     * @throws ParameterException            when the default of a parameter cannot be evaluated, or the topic the
     *                                       values fill in is null somewhere or is not a topic name; the message
     *                                       names the parameter or the field, and nothing is built
     */
    public String createOrRejectTask(Specification specification, TaskSettings settings) {
        // the store keeps what is buffered by topic, so a topic has one writer: a task on a topic a running one writes
        // to is refused, whatever its specification (K2). One lock for every task, because two tasks on one topic may
        // have different specifications
        createLock.lock();
        try {
            return createOrReject(specification, settings);
        } catch (PlanException e) {
            throw new RefusedSpecificationException(e.diagnostics());
        } catch (UnresolvedNameException e) {
            throw new RefusedSpecificationException(Diagnostic.error(e.code(), null, null, e.getMessage()));
        } finally {
            createLock.unlock();
        }
    }

    // a server without certificates cannot run a specification that names a bundle: it is refused as a bundle that is
    // not found is
    private static void requireNoCertificateBundle(Specification specification) {
        if (specification.certificate() != null) {
            throw new UnresolvedNameException(UnresolvedNameException.UNKNOWN_BUNDLE, "Unable to resolve certificate bundle: "
                    + specification.certificate() + ". The server has no " + CERTS_DIRECTORY + " and no data.collector.ssl-bundle.secrets.provider");
        }
    }

    private String createOrReject(Specification specification, TaskSettings settings) {
        // the topic, filled in with the values of the parameters and a topic name, is found without a worker, so a
        // task that is refused builds nothing: no HTTP client and no certificate factory
        String topic = Worker.topic(specification, settings.parameters(), configuration.asMap(), contentStore);
        // the topic claims are the one owner of which job works on a topic, as an integrity check and a recovery claim
        // theirs: a task on a topic one of them holds would be a second writer of a recovery's target, and a recrawl
        // that reads a topic closes the consumer a check reads it with
        Set<String> held = WorkManager.held(topic, settings.previous());
        if (!topicClaims.claim(held)) {
            LOG.warn("The specification '{}' is refused: a running task, an integrity check or a recovery uses its"
                    + " topic '{}' or its page topic, or the topic that its previous "
                    + "parameter names", specification.id(), topic);
            return null;
        }
        boolean running = false;
        workManager.lock(specification.id());
        try {
            Worker.WorkerBuilder workerBuilder = builder(specification)
                    .workerObserver(workerObserver)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(false)
                    .stopAtNumberOfIterations(settings.limit())
                    .readAhead(settings.readAhead())
                    .debug(settings.debug())
                    .previous(settings.previous());
            settings.parameters().forEach(workerBuilder::parameter);

            if (printSpecification) {
                workerBuilder.printConfiguration();
            }

            String workerId = workManager.run(workerBuilder.build(), settings.previous()).workerId.toString();
            running = true;
            startedTopics.add(topic);
            return workerId;
        } finally {
            workManager.unlock(specification.id());
            if (!running) {
                // the topics are given back when the worker finishes, onWorkerFinish
                topicClaims.release(held);
            }
        }
    }

    /**
     * Whether the content store of the server's tasks encrypts what it is given.
     *
     * @return whether it encrypts
     */
    public boolean encryptsContent() {
        return contentStore != null && contentStore.encrypted();
    }

    // what a task and a probe share: the server's configuration, the JVM's host limiters, through which every request
    // presses a host together with the others, and the server's certificates
    private Worker.WorkerBuilder builder(Specification specification) {
        Worker.WorkerBuilder workerBuilder = Worker.newBuilder()
                .configuration(configuration.asMap())
                .specification(specification)
                .shareHostLimits();
        if (businessSSLResourceComponent == null || businessSSLResourceComponent.getDelegate() == null) {
            // a directory is scanned only when it is set; before, every task walked the whole working directory (S8)
            String configuredCertBundlesPath = configuration.find(CERTS_DIRECTORY).orElse(null);
            if (configuredCertBundlesPath == null) {
                requireNoCertificateBundle(specification);
            } else {
                workerBuilder.buildCertificateFactory(Paths.get(configuredCertBundlesPath));
            }
        } else {
            BusinessSSLResourceSupplier businessSSLBundleSupplier = businessSSLResourceComponent.getDelegate();
            workerBuilder.useBusinessSSLResourceSupplier(businessSSLBundleSupplier.get());
        }
        return workerBuilder;
    }

    /**
     * Sends the one request of a function of a specification to its source, as a task of the server would send it:
     * with the server's configuration, secrets and certificates, at the gate of its host with the running tasks, and
     * through the address guard ({@link Probe}). No task is made, no topic is claimed or opened, and nothing is
     * stored.
     *
     * @param specification the model of the specification
     * @param parameters    the values given for the specification's parameters, as a task gives them
     * @param function      the id of a request function or a feed
     * @param arguments     the values of the function's parameters
     * @param within        how long the probe may take
     * @return the request sent and the answer, or the failure that kept the probe from one
     * @throws RefusedSpecificationException when the specification cannot run, as {@link #createOrRejectTask}
     * @throws ProbeRefusedException         when the function cannot be probed
     * @throws ParameterException            when the default of a parameter cannot be evaluated, or the topic is no
     *                                       topic name
     */
    public Probe.Result probe(Specification specification, Map<String, String> parameters, String function,
                              Map<String, Object> arguments, Duration within) {
        try {
            Worker.WorkerBuilder workerBuilder = builder(specification);
            parameters.forEach(workerBuilder::parameter);
            return workerBuilder.probe(function, arguments, within);
        } catch (PlanException e) {
            throw new RefusedSpecificationException(e.diagnostics());
        } catch (UnresolvedNameException e) {
            throw new RefusedSpecificationException(Diagnostic.error(e.code(), null, null, e.getMessage()));
        }
    }

    /**
     * The topics of the tasks started since the server started, the running ones among them.
     *
     * @return the topics
     */
    public Set<String> topics() {
        return Set.copyOf(startedTopics);
    }

    /**
     * The running workers.
     *
     * @return the tasks
     */
    public List<WorkManager.Task> list() {
        return workManager.list();
    }

    /**
     * Cancels a worker.
     *
     * @param workerId the worker's id
     * @return true if it was found
     */
    public boolean cancelTask(String workerId) {
        // the lock is held only while the worker's termination is set, so onWorkerFinish waits no longer than that
        UUID id;
        try {
            id = UUID.fromString(workerId);
        } catch (IllegalArgumentException _) {
            // no task has such an id
            return false;
        }
        WorkManager.JobId jobId = workManager.get(id);
        if (jobId == null) {
            LOG.warn("Worker '{}' NOT found! Maybe it was already completed.", workerId);
            return false;
        }
        workManager.lock(jobId.specificationId);
        try {
            return workManager.cancel(id);
        } finally {
            workManager.unlock(jobId.specificationId);
        }
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public void start() {
        // nop
    }

    @Override
    public void stop() {
        workManager.cancel(stopTimeout);
    }
}
