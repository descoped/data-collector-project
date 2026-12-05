package io.descoped.dc.core.executor;

import java.util.UUID;

/**
 * What a {@link WorkerObserver} is told about a worker: its id and its specification.
 */
public class WorkerObservable {
    private final UUID workerId;
    private final String specificationId;

    /**
     * Creates the observable.
     *
     * @param workerId        the worker's id
     * @param specificationId the specification's id
     */
    public WorkerObservable(UUID workerId, String specificationId) {
        this.workerId = workerId;
        this.specificationId = specificationId;
    }

    /**
     * The worker's id.
     *
     * @return the id
     */
    public UUID workerId() {
        return workerId;
    }

    /**
     * The specification's id.
     *
     * @return the id
     */
    public String specificationId() {
        return specificationId;
    }
}
