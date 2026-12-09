package io.descoped.dc.core.http;


import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Flow;

/**
 * The {@link Request} on a {@code java.net.http} request.
 */
public class HttpRequestDelegate implements Request {

    final HttpRequest httpRequest;

    private HttpRequestDelegate(HttpRequest httpRequest) {
        this.httpRequest = httpRequest;
    }

    // a request that is already built, such as one a HostMappingClient rewrote
    static HttpRequestDelegate of(HttpRequest httpRequest) {
        return new HttpRequestDelegate(Objects.requireNonNull(httpRequest));
    }

    @Override
    public String url() {
        return httpRequest.uri().toString();
    }

    @Override
    public Method method() {
        return Method.valueOf(httpRequest.method());
    }

    @Override
    public Headers headers() {
        return new Headers(Collections.unmodifiableMap(httpRequest.headers().map()));
    }

    public Object getDelegate() {
        return httpRequest;
    }

    /**
     * Builds an {@link HttpRequestDelegate}; the provider of {@link Request.Builder}. A PUT or POST needs a body of bytes
     * or a body publisher, and the body publisher must be an {@code HttpRequest.BodyPublisher}.
     */
    public static class RequestBuilder implements Request.Builder {

        String url;
        Request.Method method;
        Headers headers = new Headers();
        boolean enableExpectContinue;
        Duration timeoutDuration;
        byte[] payloadBytes;
        Flow.Publisher<ByteBuffer> bodyPublisher;

        /**
         * Creates an empty builder.
         */
        public RequestBuilder() {
            // the state is in the fields
        }

        @Override
        public Request.Builder url(String url) {
            this.url = url;
            return this;
        }

        @Override
        public Request.Builder PUT(byte[] bytes) {
            this.method = Method.PUT;
            payloadBytes = bytes;
            return this;
        }

        @Override
        public Builder PUT(Flow.Publisher<ByteBuffer> bodyPublisher) {
            this.method = Method.PUT;
            this.bodyPublisher = bodyPublisher;
            return this;
        }

        @Override
        public Request.Builder POST(byte[] bytes) {
            this.method = Method.POST;
            payloadBytes = bytes;
            return this;
        }

        @Override
        public Builder POST(Flow.Publisher<ByteBuffer> bodyPublisher) {
            this.method = Method.POST;
            this.bodyPublisher = bodyPublisher;
            return this;
        }

        @Override
        public Request.Builder GET() {
            this.method = Method.GET;
            return this;
        }

        @Override
        public Request.Builder DELETE() {
            this.method = Method.DELETE;
            return this;
        }

        @Override
        public Request.Builder HEAD() {
            this.method = Method.HEAD;
            return this;
        }

        @Override
        public Request.Builder header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        @Override
        public Builder expectContinue(boolean enable) {
            enableExpectContinue = enable;
            return this;
        }

        @Override
        public Builder timeout(Duration duration) {
            this.timeoutDuration = duration;
            return this;
        }

        // a builder for the URL; the JDK's refusal of a URL quotes it, and a URL may hold a secret, so it is replaced by
        // one that gives the reason and the place only, without the JDK's exception as its cause
        private static HttpRequest.Builder newBuilder(String url) {
            URI uri;
            try {
                uri = new URI(url);
            } catch (URISyntaxException e) {
                throw new IllegalArgumentException("The URL of the request is not a URI: " + e.getReason()
                        + " at index " + e.getIndex());
            }
            try {
                return HttpRequest.newBuilder(uri);
            } catch (IllegalArgumentException _) {
                throw new IllegalArgumentException("The URL of the request is not an http or https URL with a host");
            }
        }

        private void validate(Object... objects) {
            if (!Arrays.stream(objects).allMatch(Objects::nonNull)) {
                throw new IllegalArgumentException("Null value");
            }
        }

        @Override
        public Request build() {
            validate(url, method);

            HttpRequest.Builder httpRequestBuilder = newBuilder(url);

            switch (method) {
                case PUT:
                    if (payloadBytes != null) {
                        httpRequestBuilder.PUT(HttpRequest.BodyPublishers.ofByteArray(payloadBytes));

                    } else if (bodyPublisher != null) {
                        httpRequestBuilder.PUT((HttpRequest.BodyPublisher) bodyPublisher);

                    } else {
                        throw new IllegalStateException("PUT: either payloadBytes OR boydPublisher must be set!");
                    }

                    break;

                case POST:
                    if (payloadBytes != null) {
                        httpRequestBuilder.POST(HttpRequest.BodyPublishers.ofByteArray(payloadBytes));

                    } else if (bodyPublisher != null) {
                        httpRequestBuilder.POST((HttpRequest.BodyPublisher) bodyPublisher);

                    } else {
                        throw new IllegalStateException("POST: either payloadBytes OR boydPublisher must be set!");
                    }
                    break;

                case GET:
                    httpRequestBuilder.GET();
                    break;

                case DELETE:
                    httpRequestBuilder.DELETE();
                    break;

                case OPTIONS:
                    httpRequestBuilder.method("OPTIONS", HttpRequest.BodyPublishers.noBody());
                    break;

                case HEAD:
                    httpRequestBuilder.HEAD();
                    break;

                default:
                    throw new IllegalStateException("Unsupported method: " + method);
            }

            copyHeaders(httpRequestBuilder);

            httpRequestBuilder.expectContinue(enableExpectContinue);

            if (timeoutDuration != null) httpRequestBuilder.timeout(timeoutDuration);

            return new HttpRequestDelegate(httpRequestBuilder.build());
        }

        // copy request-headers to HttpRequest; the JDK's refusal quotes the value, which may be a secret, so it is
        // replaced by one that names the header only, without the JDK's exception as its cause
        private void copyHeaders(HttpRequest.Builder httpRequestBuilder) {
            for (Map.Entry<String, List<String>> entry : headers.asMap().entrySet()) {
                for (String value : entry.getValue()) {
                    try {
                        httpRequestBuilder.header(entry.getKey(), value);
                    } catch (IllegalArgumentException _) {
                        throw new IllegalArgumentException("The header " + entry.getKey() + " cannot be sent: its"
                                + " name is not allowed, or its value holds a control character (a line break, say)"
                                + " or a character above U+00FF");
                    }
                }
            }
        }

    }
}
