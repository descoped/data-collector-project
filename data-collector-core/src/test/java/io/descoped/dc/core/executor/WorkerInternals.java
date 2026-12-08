package io.descoped.dc.core.executor;

import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.http.Client;

import java.util.function.UnaryOperator;

import java.time.Clock;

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
     * Gives the builder what a crawl with {@code revisit after} reads the time from.
     */
    public static void clock(Worker.WorkerBuilder builder, Clock clock) {
        builder.clock(clock);
    }

    /**
     * Gives the builder what resolves a host name for the worker's address guard.
     */
    public static void addressResolver(Worker.WorkerBuilder builder, AddressGuard.Resolver resolver) {
        builder.addressResolver(resolver);
    }

    /**
     * Gives the builder what the worker's HTTP client is wrapped in.
     */
    public static void httpClient(Worker.WorkerBuilder builder, UnaryOperator<Client> wrapper) {
        builder.httpClient(wrapper);
    }
}
