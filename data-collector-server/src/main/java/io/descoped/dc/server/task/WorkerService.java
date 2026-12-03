package io.descoped.dc.server.task;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.application.spi.Service;
import io.descoped.dc.application.ssl.BusinessSSLResourceSupplier;
import io.descoped.dc.core.executor.UnresolvedNameException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObservable;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.health.HealthWorkerHistoryResource;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.server.ServerStop;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.specification.RefusedSpecificationException;
import io.descoped.dc.server.ssl.BusinessSSLResourceComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Runs specifications as workers, one at a time for each specification id.
 */
public class WorkerService implements Service {

    /**
     * The code of the diagnostic of a specification without an id.
     */
    public static final String NO_ID = "specification.no-id";

    /**
     * The code of the diagnostic of a specification whose context sets no topic.
     */
    public static final String NO_TOPIC = "specification.no-topic";

    private static final String CERTS_DIRECTORY = "data.collector.certs.directory";

    private static final Logger LOG = LoggerFactory.getLogger(WorkerService.class);

    // how long stop() waits for the workers it cancels

    private final DynamicConfiguration configuration;
    private final Duration stopTimeout;
    private final HealthResourceFactory healthResourceFactory;
    private final WorkManager workManager = new WorkManager();
    private final Lock createLock = new ReentrantLock();
    private final BusinessSSLResourceComponent businessSSLResourceComponent;
    private final boolean printSpecification;
    private final WorkerObserver workerObserver;
    private final Consumer<WorkerLifecycleCallback> workerLifecycleCallback;
    private final ContentStore contentStore;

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
     */
    public WorkerService(DynamicConfiguration configuration,
                         HealthResourceFactory healthResourceFactory,
                         BusinessSSLResourceComponent businessSSLResourceComponent,
                         ContentStoreComponent contentStoreComponent,
                         boolean printSpecification,
                         Consumer<WorkerLifecycleCallback> workerLifecycleCallback) {
        this.configuration = configuration;
        this.stopTimeout = ServerStop.timeout(configuration);
        this.healthResourceFactory = healthResourceFactory;
        this.businessSSLResourceComponent = businessSSLResourceComponent;
        this.printSpecification = printSpecification;
        this.workerLifecycleCallback = workerLifecycleCallback;
        this.workerObserver = new WorkerObserver(this::onWorkerStart, this::onWorkerFinish);
        this.contentStore = contentStoreComponent.getDelegate();
    }

    void onWorkerStart(WorkerObservable observable) {
        Optional<Consumer<WorkerLifecycleCallback>> workerLifecycleConsumer = Optional.ofNullable(this.workerLifecycleCallback);
        AtomicReference<WorkerStatus> workerStatus = new AtomicReference<>(WorkerStatus.RUNNING);

        workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_BEFORE_TRY_LOCK, workManager, observable, workerStatus.get())));
        workManager.lock(observable.specificationId());
        workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_AFTER_TRY_LOCK, workManager, observable, workerStatus.get())));
        try {
            LOG.info("Start worker: {}", observable.workerId());
            HealthWorkerResource healthWorkerResource = healthResourceFactory.createAndAdddHealthResource(observable.workerId(), HealthWorkerResource.class);
            observable.context().services().register(HealthWorkerMonitor.class, healthWorkerResource.getMonitor());
            workerStatus.set(healthWorkerResource.getMonitor().status());
        } finally {
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_BEFORE_UNLOCK, workManager, observable, workerStatus.get())));
            workManager.unlock(observable.specificationId());
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_START_AFTER_UNLOCK, workManager, observable, workerStatus.get())));
        }
    }

    void onWorkerFinish(WorkerObservable observable, WorkerStatus status) {
        Optional<Consumer<WorkerLifecycleCallback>> workerLifecycleConsumer = Optional.ofNullable(this.workerLifecycleCallback);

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
            workManager.remove(observable.workerId());
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_AFTER_REMOVE_WORKER, workManager, observable, status)));

            HealthWorkerResource healthWorkerResource = healthResourceFactory.getHealthResource(observable.workerId());
            healthResourceFactory.removeHealthResource(observable.workerId());
            healthResourceFactory.getHealthResource(HealthWorkerHistoryResource.class).add(healthWorkerResource);
        } finally {
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_BEFORE_UNLOCK, workManager, observable, status)));
            workManager.unlock(observable.specificationId());
            workerLifecycleConsumer.ifPresent(callback -> callback.accept(new WorkerLifecycleCallback(WorkerLifecycleCallback.Kind.ON_FINISH_AFTER_UNLOCK, workManager, observable, status)));
        }
    }

    /**
     * Starts a worker for a specification, unless one runs for its id or a running one writes to its topic.
     *
     * @param specification the specification
     * @return the worker's id, or {@code null} if the task was rejected: the id is empty, a task with the id runs, or
     * a running task writes to the topic
     * @throws RefusedSpecificationException when the specification cannot run: it has no id or no topic, it does not
     *                                       compile, or it names a processor or a certificate bundle the server does
     *                                       not have; then no worker is built and no topic is opened
     */
    public String createOrRejectTask(Specification specification) {
        if (specification.id() == null) {
            throw new RefusedSpecificationException(Diagnostic.error(NO_ID, null, null, "The specification has no id"));
        }
        if ("".equals(specification.id())) {
            LOG.warn("The specification id is empty!");
            return null;
        }

        // the store keeps what is buffered by topic, so a topic has one writer: a second specification on a topic a
        // running one writes to is refused, as a second run of the same specification is (K2). One lock for every
        // task, because the two specifications have different ids
        createLock.lock();
        try {
            return createOrReject(specification);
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
        Security security = specification.security();
        if (security != null && security.sslBundleName() != null) {
            throw new UnresolvedNameException(UnresolvedNameException.UNKNOWN_BUNDLE, "Unable to resolve certificate bundle: "
                    + security.sslBundleName() + ". The server has no " + CERTS_DIRECTORY + " and no data.collector.sslBundle.provider");
        }
    }

    // the topic of the specification's context, which a specification read from JSON may leave out
    private static String topic(Specification specification) {
        try {
            return specification.flowContext().topic();
        } catch (IllegalStateException e) {
            throw new RefusedSpecificationException(Diagnostic.error(NO_TOPIC, null, null, e.getMessage()));
        }
    }

    private String createOrReject(Specification specification) {
        workManager.lock(specification.id());
        try {
            if (workManager.isRunning(specification.id())) {
                LOG.warn("The specification '{}' is already running!", specification.id());
                return null;
            }
            String topic = topic(specification);
            if (workManager.isWritten(WorkManager.topics(topic))) {
                LOG.warn("The specification '{}' is refused: a running specification writes to its topic '{}'", specification.id(), topic);
                return null;
            }

            Worker.WorkerBuilder workerBuilder = Worker.newBuilder()
                    .configuration(configuration.asMap())
                    .workerObserver(workerObserver)
                    .specification(specification)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(false);

            if (printSpecification) {
                workerBuilder.printConfiguration();
            }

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

            return workManager.run(workerBuilder).workerId.toString();
        } finally {
            workManager.unlock(specification.id());
        }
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
        WorkManager.JobId jobId = workManager.get(UUID.fromString(workerId));
        if (jobId == null) {
            LOG.warn("Worker '{}' NOT found! Maybe it was already completed.", workerId);
            return false;
        }
        workManager.lock(jobId.specificationId);
        try {
            return workManager.cancel(UUID.fromString(workerId));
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
