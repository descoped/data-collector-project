package io.descoped.dc.testkit;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.executor.WorkerStatus;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

// builds the worker of a case: dc's worker, of which the kit gives out only what runs it, stops it and tells how it
// ended, so no class of the kit hands out a type of core (TestKitApiTest). dc's own tests compile a variant of this
// class in its place (data-collector-testkit/src/engine/java), which also gives their builder what they give it and
// keeps the worker for them; the kit's jar has no such way in.
final class CaseWorkers {

    private CaseWorkers() {
    }

    static BuiltWorker build(SpecificationCase owner, Specification model, ContentStore store,
                             Map<String, String> configuration, boolean refuseUnmapped, WorkerSettings settings) {
        AtomicReference<WorkerStatus> status = new AtomicReference<>();
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(model)
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(outcome)));
        if (refuseUnmapped) {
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
        Worker worker = builder.build();
        return new BuiltWorker(worker.getWorkerId(), worker.topic(), worker::run, worker::terminate,
                () -> statusOf(status.get()));
    }

    private static RunStatus statusOf(WorkerStatus heard) {
        return heard == null ? null : RunStatus.valueOf(heard.name());
    }
}
