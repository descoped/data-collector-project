package io.descoped.dc.core.executor;

import io.descoped.dc.core.http.AddressGuard;

/**
 * What the tests outside this package read of a worker, and give its builder, that the embedding API does not have.
 */
public final class WorkerInternals {

    private WorkerInternals() {
    }

    /**
     * A service of a worker, as {@code Worker.services()} gives it.
     */
    public static <R> R service(Worker worker, Class<R> type) {
        return worker.services().get(type);
    }

    /**
     * Gives the builder what resolves a host name for the worker's address guard.
     */
    public static void addressResolver(Worker.WorkerBuilder builder, AddressGuard.Resolver resolver) {
        builder.addressResolver(resolver);
    }
}
