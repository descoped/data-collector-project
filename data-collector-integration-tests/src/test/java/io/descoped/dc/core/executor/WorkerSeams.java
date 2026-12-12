package io.descoped.dc.core.executor;

import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;
import io.descoped.dc.core.limits.HostLimiters;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What the integration tests give a worker's builder that the embedding API does not have, as core's own tests do
 * through their {@code WorkerInternals}: the integration tests run on the class path, so this class, in the builder's
 * package, reaches its package-private seams, and the engine's packages that are not exported. A journey and a
 * connector run only here, where the fetchers and the connectors of the tests are installed.
 */
public final class WorkerSeams {

    private WorkerSeams() {
    }

    /**
     * Clears the host limiters of the JVM, which the workers of a test share when their builders call
     * {@link Worker.WorkerBuilder#shareHostLimits()}: a case starts from no host.
     */
    public static void clearSharedHosts() {
        HostLimiters.shared().clear();
    }

    /**
     * What the runs on the JVM's host limiters left behind, as core's {@code EngineCase} asserts it: the places at a
     * host not given back, and the hosts a run has not left.
     *
     * @return each, as text; empty when every run gave back every place it took and left its hosts
     */
    public static List<String> hostsLeft() {
        List<String> left = new java.util.ArrayList<>();
        int open = HostLimiters.shared().openPasses();
        if (open != 0) {
            left.add(open + " places at a host not given back");
        }
        HostLimiters.shared().hosts().stream().filter(host -> host.runs() > 0)
                .forEach(host -> left.add("a run has not left " + host.host()));
        return left;
    }

    /**
     * Records every request the worker sends through its HTTP client, with its response.
     *
     * @param builder the builder
     * @return what is recorded, as the run goes
     */
    public static Recording recording(Worker.WorkerBuilder builder) {
        Recording recording = new Recording();
        builder.httpClient(recording::wrap);
        return recording;
    }

    /**
     * A request and its response, the very objects of the run.
     *
     * @param request  the request
     * @param response its response
     */
    public record Exchange(Request request, Response response) {
    }

    /**
     * Every request a run sent through its client, with its response.
     */
    public static final class Recording {
        private final List<Exchange> exchanges = new CopyOnWriteArrayList<>();

        private Recording() {
        }

        /**
         * The exchanges whose URL ends with the path, in the order they were sent.
         *
         * @param path the path
         * @return the exchanges
         */
        public List<Exchange> exchanges(String path) {
            return exchanges.stream().filter(exchange -> exchange.request().url().endsWith(path)).toList();
        }

        private Response kept(Request request, Response response) {
            exchanges.add(new Exchange(request, response));
            return response;
        }

        private Client wrap(Client client) {
            return new Client() {
                @Override
                public Version version() {
                    return client.version();
                }

                @Override
                public Response send(Request request) {
                    return kept(request, client.send(request));
                }

                @Override
                public <R> Response send(Request request, BodyHandler<R> bodyHandler) {
                    return kept(request, client.send(request, bodyHandler));
                }

                @Override
                public CompletableFuture<Response> sendAsync(Request request) {
                    return client.sendAsync(request).thenApply(response -> kept(request, response));
                }

                @Override
                public <R> CompletableFuture<Response> sendAsync(Request request, BodyHandler<R> bodyHandler) {
                    return client.sendAsync(request, bodyHandler).thenApply(response -> kept(request, response));
                }

                @Override
                public Object getDelegate() {
                    return client.getDelegate();
                }

                @Override
                public void close() {
                    client.close();
                }
            };
        }
    }
}
