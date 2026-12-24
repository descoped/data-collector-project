package io.descoped.dc.testkit;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Probe;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

// builds the worker of a case: dc's worker, of which the kit gives out only what runs it, stops it and tells how it
// ended, so no class of the kit hands out a type of core (TestKitApiTest). dc's own tests compile a variant of this
// class in its place (data-collector-testkit/src/engine/java), which also gives their builder what they give it and
// keeps the worker for them; the kit's jar has no such way in.
final class CaseWorkers {

    private CaseWorkers() {
    }

    // the worker of a model the case builds: with the case's configuration and settings, refusing the origins it
    // did not map unless it allows real requests
    static BuiltWorker build(SpecificationCase owner, Specification model, ContentStore store) {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(model)
                .contentStore(store)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(outcome)));
        configure(owner, builder);
        Worker worker = builder.build();
        return new BuiltWorker(worker.getWorkerId(), worker.topic(), worker::run, worker::terminate,
                () -> statusOf(status.get()));
    }

    // the request of one function sent as the case's worker would send it, with no step run and nothing stored
    static Probed probe(SpecificationCase owner, Specification model, ContentStore store, String function,
                        Map<String, ?> arguments, Duration within) {
        // the store is the builder's as for a worker; the probe replaces it with one that keeps nothing
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(model).contentStore(store);
        configure(owner, builder);
        Probe.Result result = builder.probe(function, arguments, within);
        Probe.Sent sent = result.request();
        Probe.Answer answer = result.answer();
        return new Probed(sent == null ? null : sent.method(), sent == null ? null : sent.url(),
                sent == null ? Map.of() : sent.headers(), answer == null ? null : answer.status(),
                answer == null ? null : answer.finalUrl(), answer == null ? Map.of() : answer.headers(),
                answer == null ? null : answer.contentType(), answer == null ? null : answer.body(),
                result.failure());
    }

    // gives a worker's builder what the case has: its configuration and settings, and the refusal of the origins it did
    // not map unless it allows real requests. The builder is a type of core, which no signature of the kit names, so it
    // comes as an Object
    private static void configure(SpecificationCase owner, Object ofCore) {
        Worker.WorkerBuilder builder = (Worker.WorkerBuilder) ofCore;
        WorkerSettings settings = owner.settings();
        builder.configuration(owner.configuration())
                .keepContentStoreOpenOnWorkerCompletion(true);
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
    }

    private static RunStatus statusOf(WorkerStatus heard) {
        return heard == null ? null : RunStatus.valueOf(heard.name());
    }
}
