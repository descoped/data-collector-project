package io.descoped.dc.core.http;


import javax.net.ssl.SSLSession;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Optional;

import static java.util.Optional.ofNullable;

/**
 * The {@link Response} read from a {@code java.net.http} response: its URL, headers, status code, a copy of its body,
 * the previous response, if any, and the version of TLS it came over.
 */
public class HttpResponseDelegate implements Response {

    final String url;
    final Headers headers;
    final int statusCode;
    final byte[] payload;
    final BodyHandler<?> bodyHandler;
    final Response previousResponse;
    final String tlsProtocol;

    private HttpResponseDelegate(String url,
                                 Headers headers,
                                 int statusCode,
                                 byte[] payload,
                                 BodyHandler<?> bodyHandler,
                                 Response previousResponse,
                                 String tlsProtocol) {
        this.url = url;
        this.headers = headers;
        this.statusCode = statusCode;
        this.payload = payload;
        this.bodyHandler = bodyHandler;
        this.previousResponse = previousResponse;
        this.tlsProtocol = tlsProtocol;
    }

    @Override
    public String url() {
        return url;
    }

    @Override
    public Headers headers() {
        return headers;
    }

    @Override
    public int statusCode() {
        return statusCode;
    }

    @Override
    public byte[] body() {
        return payload;
    }

    @Override
    public <R> Optional<BodyHandler<R>> bodyHandler() {
        @SuppressWarnings("unchecked") // the caller asks for the body type it gave
        BodyHandler<R> handler = (BodyHandler<R>) bodyHandler;
        return Optional.ofNullable(handler);
    }

    @Override
    public Optional<Response> previousResponse() {
        return ofNullable(previousResponse);
    }

    @Override
    public Optional<String> tlsProtocol() {
        return ofNullable(tlsProtocol);
    }

    /**
     * Builds an {@link HttpResponseDelegate} from a {@code java.net.http} response; the provider of
     * {@link Response.Builder}. Without a response it builds an empty response with status 406 (Not Acceptable).
     */
    @SuppressWarnings("unchecked")
    public static class ResponseBuilder implements Builder {

        HttpResponse<byte[]> httpResponse;
        BodyHandler<?> bodyHandler;

        /**
         * Creates an empty builder.
         */
        public ResponseBuilder() {
            // the state is in the fields
        }

        @Override
        public Builder delegate(Object delegate) {
            this.httpResponse = (HttpResponse<byte[]>) delegate;
            return this;
        }

        @Override
        public <R> void bodyHandler(BodyHandler<R> bodyHandler) {
            this.bodyHandler = bodyHandler;
        }

        private Response previousResponse() {
            if (httpResponse != null && httpResponse.previousResponse().isPresent()) {
                HttpResponse<byte[]> response = httpResponse.previousResponse().orElseThrow();
                return Response.newResponseBuilder().delegate(response).build();
            }
            return null;
        }

        @Override
        public Response build() {
            if (httpResponse == null) {
                return new HttpResponseDelegate(
                        "",
                        new Headers(new LinkedHashMap<>()),
                        HttpStatus.HTTP_NOT_ACCEPTABLE.code(),
                        new byte[0],
                        bodyHandler,
                        previousResponse(),
                        null
                );
            }
            byte[] body = httpResponse.body() == null ? new byte[0] : Arrays.copyOf(httpResponse.body(), httpResponse.body().length);
            BodyHandler<?> handler = bodyHandler;
            if (handler != null && handler.inMemory().isPresent()) {
                // a handler that held the body in memory: it is the body of the response
                body = handler.inMemory().get();
                handler = null;
            }
            return new HttpResponseDelegate(
                    httpResponse.uri().toString(),
                    new Headers(httpResponse.headers().map()),
                    httpResponse.statusCode(),
                    body,
                    handler,
                    previousResponse(),
                    httpResponse.sslSession().map(SSLSession::getProtocol).orElse(null)
            );
        }
    }

}
