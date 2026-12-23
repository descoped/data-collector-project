package io.descoped.dc.testkit;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Probe;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The variant of the kit's CaseWorkers that dc's own tests compile in its place, never in the kit's jar: it builds a
 * case's worker as the kit's does, then gives the builder what dc's tests give it through
 * {@link io.descoped.dc.testkit.engine.CaseEngine}, and keeps the worker for them. Core compiles the kit's sources
 * without the kit's own CaseWorkers and with this folder (data-collector-core/pom.xml); the integration tests, on the
 * class path, compile this folder, whose classes come before the kit's jar there.
 */
public final class CaseWorkers {

    // what dc's tests give the builders of a case, and what they do with its workers once built
    private static final Map<SpecificationCase, List<BiConsumer<Worker.WorkerBuilder, ContentStore>>> CUSTOMIZATIONS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<SpecificationCase, List<Consumer<Worker>>> ON_BUILT =
            Collections.synchronizedMap(new WeakHashMap<>());
    // dc's worker of each worker a case built, while the case's worker is held
    private static final Map<BuiltWorker, Worker> WORKERS = Collections.synchronizedMap(new WeakHashMap<>());

    private CaseWorkers() {
    }

    // the worker of a model the case builds: with the case's configuration and settings, refusing the origins it
    // did not map unless it allows real requests
    static BuiltWorker build(SpecificationCase owner, Specification model, ContentStore store) {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        Worker.WorkerBuilder builder = builder(owner, model, store, status);
        Worker worker = builder.build();
        BuiltWorker built = new BuiltWorker(worker.getWorkerId(), worker.topic(), worker::run, worker::terminate,
                () -> statusOf(status.get()));
        WORKERS.put(built, worker);
        copy(ON_BUILT, owner).forEach(each -> each.accept(worker));
        return built;
    }

    // the request of one function sent as the case's worker would send it, with no step run and nothing stored
    static Probed probe(SpecificationCase owner, Specification model, ContentStore store, String function,
                        Map<String, ?> arguments, Duration within) {
        // the store is the builder's as for a worker; the probe replaces it with one that keeps nothing
        Probe.Result result = builder(owner, model, store, new AtomicReference<>()).probe(function, arguments, within);
        Probe.Sent sent = result.request();
        Probe.Answer answer = result.answer();
        return new Probed(sent == null ? null : sent.method(), sent == null ? null : sent.url(),
                sent == null ? Map.of() : sent.headers(), answer == null ? null : answer.status(),
                answer == null ? null : answer.finalUrl(), answer == null ? Map.of() : answer.headers(),
                answer == null ? null : answer.contentType(), answer == null ? null : answer.body(),
                result.failure());
    }

    // the builder of a worker of the case: with the case's configuration and settings, refusing the origins it did not
    // map unless it allows real requests
    private static Worker.WorkerBuilder builder(SpecificationCase owner, Specification model, ContentStore store,
                                                AtomicReference<WorkerStatus> status) {
        WorkerSettings settings = owner.settings();
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(model)
                .configuration(owner.configuration())
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(outcome)));
        if (!owner.allowsRealRequests()) {
            builder.destinationCheck(SpecificationCase::unmapped);
        }
        settings.parameters.forEach(builder::parameter);
        settings.headers.forEach(builder::header);
        settings.processors.forEach(builder::processor);
        if (settings.topic != null) {
            builder.topic(settings.topic);
        }
        if (settings.limit != null) {
            builder.stopAtNumberOfIterations(settings.limit);
        }
        if (settings.readAhead != null) {
            builder.readAhead(settings.readAhead);
        }
        if (settings.previous != null) {
            builder.previous(settings.previous);
        }
        if (settings.certificates != null) {
            builder.buildCertificateFactory(settings.certificates);
        }
        if (settings.clock != null) {
            builder.clock(settings.clock);
        }
        for (BiConsumer<Worker.WorkerBuilder, ContentStore> customization : copy(CUSTOMIZATIONS, owner)) {
            customization.accept(builder, store);
        }
        return builder;
    }

    /**
     * Gives the builder of every worker the case builds from now on what a test gives it, with the store the worker
     * writes to, after the case's own settings.
     *
     * @param owner         the case
     * @param customization what it does with the builder and the store
     */
    public static void customize(SpecificationCase owner, BiConsumer<Worker.WorkerBuilder, ContentStore> customization) {
        CUSTOMIZATIONS.computeIfAbsent(owner, _ -> Collections.synchronizedList(new ArrayList<>())).add(customization);
    }

    /**
     * Does something with every worker the case builds from now on, once it is built.
     *
     * @param owner the case
     * @param built what it does with the worker
     */
    public static void onBuilt(SpecificationCase owner, Consumer<Worker> built) {
        ON_BUILT.computeIfAbsent(owner, _ -> Collections.synchronizedList(new ArrayList<>())).add(built);
    }

    /**
     * Forgets what dc's tests gave a case, which closes: what a test gave holds the case, so it is let go here.
     *
     * @param owner the case
     */
    public static void forget(SpecificationCase owner) {
        CUSTOMIZATIONS.remove(owner);
        ON_BUILT.remove(owner);
    }

    /**
     * dc's worker of a worker a case built.
     *
     * @param built the built worker
     * @return the worker
     */
    public static Worker worker(BuiltWorker built) {
        Worker worker = WORKERS.get(built);
        if (worker == null) {
            throw new IllegalArgumentException("No case built " + built);
        }
        return worker;
    }

    /**
     * dc's worker of a run.
     *
     * @param run the run
     * @return the worker
     */
    public static Worker worker(Run run) {
        return worker(run.built());
    }

    private static <T> List<T> copy(Map<SpecificationCase, List<T>> all, SpecificationCase owner) {
        List<T> each = all.get(owner);
        if (each == null) {
            return List.of();
        }
        synchronized (each) {
            return List.copyOf(each);
        }
    }

    private static RunStatus statusOf(WorkerStatus heard) {
        return heard == null ? null : RunStatus.valueOf(heard.name());
    }
}
