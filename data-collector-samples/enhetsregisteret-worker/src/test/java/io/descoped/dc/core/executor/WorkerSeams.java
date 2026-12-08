package io.descoped.dc.core.executor;

import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What the samples' tests give a worker's builder that the embedding API does not have, as core's own tests do
 * through their {@code WorkerInternals}: the samples run on the class path, so this class, in the builder's package,
 * reaches its package-private seams. A journey runs only here, where the fetchers of the tests are installed.
 */
public final class WorkerSeams {

    private WorkerSeams() {
    }

    /**
     * Records every request the worker sends through its HTTP client, with its response.
     *
     * @param builder the builder
     * @return what is recorded, as the run goes
     */
    public static Recording record(Worker.WorkerBuilder builder) {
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

        private Response record(Request request, Response response) {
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
                    return record(request, client.send(request));
                }

                @Override
                public <R> Response send(Request request, BodyHandler<R> bodyHandler) {
                    return record(request, client.send(request, bodyHandler));
                }

                @Override
                public CompletableFuture<Response> sendAsync(Request request) {
                    return client.sendAsync(request).thenApply(response -> record(request, response));
                }

                @Override
                public <R> CompletableFuture<Response> sendAsync(Request request, BodyHandler<R> bodyHandler) {
                    return client.sendAsync(request, bodyHandler).thenApply(response -> record(request, response));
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
