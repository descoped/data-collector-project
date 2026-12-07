package io.descoped.dc.core.http;


import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.Authenticator;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;

/**
 * The {@link Client} on the {@code java.net.http} client. Sending wraps an {@code IOException}, or an interruption
 * (with the interrupt status kept), in a {@code RuntimeException}.
 */
public class HttpClientDelegate implements Client {

    final HttpClient httpClient;

    private HttpClientDelegate(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    @Override
    public Version version() {
        return Version.valueOf(httpClient.version().name());
    }

    @Override
    public Response send(Request request) {
        try {
            HttpResponse<byte[]> httpResponse = httpClient.send((HttpRequest) request.getDelegate(), HttpResponse.BodyHandlers.ofByteArray());
            Response.Builder responseBuilder = Response.newResponseBuilder();
            responseBuilder.delegate(httpResponse);
            return responseBuilder.build();

        } catch (IOException e) {
            throw new RuntimeException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    @Override
    public <R> Response send(Request request, BodyHandler<R> bodyHandler) {
        try {
            HttpResponse<Void> httpResponse = httpClient.send((HttpRequest) request.getDelegate(),
                    handler(bodyHandler));
            Response.Builder responseBuilder = Response.newResponseBuilder();
            responseBuilder.bodyHandler(bodyHandler);
            responseBuilder.delegate(httpResponse);
            return responseBuilder.build();

        } catch (IOException e) {
            throw new RuntimeException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    @Override
    public CompletableFuture<Response> sendAsync(Request request) {
        return httpClient.sendAsync((HttpRequest) request.getDelegate(), HttpResponse.BodyHandlers.ofByteArray())
                .thenApply(httpResponse -> {
                    Response.Builder responseBuilder = Response.newResponseBuilder();
                    responseBuilder.delegate(httpResponse);
                    return responseBuilder.build();
                });
    }

    @Override
    public <R> CompletableFuture<Response> sendAsync(Request request, BodyHandler<R> bodyHandler) {
        return httpClient.sendAsync((HttpRequest) request.getDelegate(), handler(bodyHandler))
                .thenApply(httpResponse -> {
                    Response.Builder responseBuilder = Response.newResponseBuilder();
                    responseBuilder.bodyHandler(bodyHandler);
                    responseBuilder.delegate(httpResponse);
                    return responseBuilder.build();
                });
    }

    // the body handler as java.net.http reads one: told the headers, and waited for until it is done, which a handler
    // that refuses the body is before the body ends
    private static HttpResponse.BodyHandler<Void> handler(BodyHandler<?> bodyHandler) {
        return info -> {
            bodyHandler.onResponse(new Headers(info.headers().map()));
            return new HttpResponse.BodySubscriber<>() {
                @Override
                public CompletionStage<Void> getBody() {
                    return bodyHandler.completion().thenApply(_ -> null);
                }

                @Override
                public void onSubscribe(Flow.Subscription subscription) {
                    bodyHandler.onSubscribe(subscription);
                }

                @Override
                public void onNext(List<ByteBuffer> item) {
                    bodyHandler.onNext(item);
                }

                @Override
                public void onError(Throwable throwable) {
                    bodyHandler.onError(throwable);
                }

                @Override
                public void onComplete() {
                    bodyHandler.onComplete();
                }
            };
        };
    }

    @Override
    public Object getDelegate() {
        return httpClient;
    }

    @Override
    public void close() {
        // not HttpClient.close(), which waits for the requests in flight: one a server never answers would hold the
        // worker's end
        httpClient.shutdownNow();
    }

    /**
     * Builds an {@link HttpClientDelegate}; the provider of {@link Client.Builder}. The default version is HTTP/2. The
     * client never follows a redirect.
     * The trust manager is not kept: the client takes its trust managers from the SSL context.
     */
    public static class ClientBuilder implements Builder {

        private Version version = Version.HTTP_2;
        private int priority = 0;
        private Authenticator authenticator;
        private SSLContext sslContext;
        private SSLParameters sslParameters;
        private Executor executor;
        private Duration duration;
        private ProxySelector proxySelector;

        /**
         * Creates an empty builder.
         */
        public ClientBuilder() {
            // the state is in the fields
        }

        @Override
        public Builder version(Version version) {
            this.version = version;
            return this;
        }

        @Override
        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        @Override
        public Builder authenticator(Authenticator authenticator) {
            this.authenticator = authenticator;
            return this;
        }

        @Override
        public Builder sslContext(SSLContext sslContext) {
            this.sslContext = sslContext;
            return this;
        }

        @Override
        public Builder sslParameters(SSLParameters sslParameters) {
            this.sslParameters = sslParameters;
            return this;
        }

        @Override
        public Builder x509TrustManager(X509TrustManager trustManager) {
            // not kept: the Java HttpClient takes its trust managers from the SSLContext
            return this;
        }

        @Override
        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        @Override
        public Builder connectTimeout(Duration duration) {
            this.duration = duration;
            return this;
        }

        @Override
        public Builder proxy(ProxySelector proxySelector) {
            this.proxySelector = proxySelector;
            return this;
        }

        @Override
        public Client build() {
            HttpClient.Builder httpClientBuilder = HttpClient.newBuilder();

            switch (version) {
                case HTTP_1_1:
                    httpClientBuilder.version(HttpClient.Version.HTTP_1_1);
                    break;

                case HTTP_2:
                    httpClientBuilder.version(HttpClient.Version.HTTP_2);
                    break;
                default:
                    throw new IllegalStateException();
            }

            if (priority > 0) httpClientBuilder.priority(priority);

            if (authenticator != null) httpClientBuilder.authenticator(authenticator);

            if (sslContext != null) {
                httpClientBuilder.sslContext(sslContext);
            }

            if (sslParameters != null) httpClientBuilder.sslParameters(sslParameters);

            if (executor != null) httpClientBuilder.executor(executor);

            if (duration != null) httpClientBuilder.connectTimeout(duration);

            // the client follows no redirect: dc follows each hop itself
            httpClientBuilder.followRedirects(HttpClient.Redirect.NEVER);

            if (proxySelector != null) httpClientBuilder.proxy(proxySelector);

            return new HttpClientDelegate(httpClientBuilder.build());
        }
    }

}
