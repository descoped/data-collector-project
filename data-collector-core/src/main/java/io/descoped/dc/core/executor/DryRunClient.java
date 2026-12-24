package io.descoped.dc.core.executor;

import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Headers;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The HTTP client of a dry run: it answers the first request with the saved response, and sends nothing. The request
 * it answered is kept, as the engine made it. Any other request fails without leaving: a dry run follows no call,
 * and tries no request again.
 * <p>
 * The names of the saved response's headers are given in lower case, as {@code java.net.http} gives them to a run.
 * The body goes through the request's body handler, as from a server, so the most dc reads holds; the saved body is
 * the body decoded already, so no content coding is decoded here, whatever the saved headers say.
 */
final class DryRunClient implements Client {

    private final DryRun.SavedResponse saved;
    private final AtomicReference<Request> answered = new AtomicReference<>();

    DryRunClient(DryRun.SavedResponse saved) {
        this.saved = saved;
    }

    /**
     * The request the client answered.
     *
     * @return the request, or {@code null} when none came
     */
    Request answered() {
        return answered.get();
    }

    @Override
    public Version version() {
        return Version.HTTP_1_1;
    }

    @Override
    public Response send(Request request) {
        return sendAsync(request).join();
    }

    @Override
    public <R> Response send(Request request, BodyHandler<R> bodyHandler) {
        return sendAsync(request, bodyHandler).join();
    }

    @Override
    public CompletableFuture<Response> sendAsync(Request request) {
        if (!answered.compareAndSet(null, request)) {
            return refused();
        }
        return CompletableFuture.completedFuture(new Saved(request.url(), headers(), saved.status(), saved.body(), null));
    }

    @Override
    public <R> CompletableFuture<Response> sendAsync(Request request, BodyHandler<R> bodyHandler) {
        if (!answered.compareAndSet(null, request)) {
            return refused();
        }
        bodyHandler.onSubscribe(new Flow.Subscription() {
            @Override
            public void request(long n) {
                // the body is given at once below
            }

            @Override
            public void cancel() {
                // nothing to stop
            }
        });
        if (saved.body().length > 0) {
            bodyHandler.onNext(List.of(ByteBuffer.wrap(saved.body())));
        }
        bodyHandler.onComplete();
        // a handler refuses a saved body over the most dc reads, as it refuses a source's
        return bodyHandler.completion().toCompletableFuture().thenApply(_ -> {
            Optional<byte[]> inMemory = bodyHandler.inMemory();
            return new Saved(request.url(), headers(), saved.status(), inMemory.orElseGet(() -> new byte[0]),
                    inMemory.isPresent() ? null : bodyHandler);
        });
    }

    private static CompletableFuture<Response> refused() {
        return CompletableFuture.failedFuture(new IllegalStateException(
                "A dry run sends no request: it has one response, for the function's own request"));
    }

    private Headers headers() {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        saved.headers().forEach((name, values) ->
                headers.computeIfAbsent(name.toLowerCase(Locale.ROOT), _ -> new ArrayList<>()).addAll(values));
        return new Headers(headers);
    }

    @Override
    public Object getDelegate() {
        return this;
    }

    @Override
    public void close() {
        // nothing is open
    }

    // the saved response, as the answer of a request
    private record Saved(String url, Headers headers, int statusCode, byte[] body, BodyHandler<?> handler)
            implements Response {

        @Override
        public <R> Optional<BodyHandler<R>> bodyHandler() {
            @SuppressWarnings("unchecked") // the caller asks for the body type it gave
            BodyHandler<R> bodyHandler = (BodyHandler<R>) handler;
            return Optional.ofNullable(bodyHandler);
        }

        @Override
        public Optional<Response> previousResponse() {
            return Optional.empty();
        }

        // equal on the content of the body, as on the other components
        @Override
        public boolean equals(Object other) {
            return other instanceof Saved(var otherUrl, var otherHeaders, int otherStatusCode, var otherBody, var otherHandler)
                    && Objects.equals(url, otherUrl) && Objects.equals(headers, otherHeaders) && statusCode == otherStatusCode
                    && Arrays.equals(body, otherBody) && Objects.equals(handler, otherHandler);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(url, headers, statusCode, handler) + Arrays.hashCode(body);
        }

        // the status and the body's size: not the URL, which may hold a secret value, and not the body
        @Override
        public String toString() {
            return "Saved[statusCode=" + statusCode + ", body=" + body.length + " bytes]";
        }
    }
}
