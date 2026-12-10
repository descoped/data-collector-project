package io.descoped.dc.core.engine;

import io.descoped.dc.core.document.FileBodyHandler;
import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Headers;
import io.descoped.dc.core.http.Response;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * What a fetcher of a provider fetched, as the engine reads a response: its final URL, its headers, its status, or
 * {@code -1} for a fetch without one, and its body, in memory or, for an item stream, in the file of the request.
 */
public final class FetchedResponse implements Response {

    /**
     * The status of a fetch without one.
     */
    static final int NO_STATUS = -1;

    private final String url;
    private final Headers headers;
    private final OptionalInt status;
    private final byte[] body;
    private final FileBodyHandler file;
    private final String contentType;

    /**
     * The response.
     *
     * @param url     the URL the fetch ended at
     * @param headers the headers it gave
     * @param status  its status, or empty
     * @param body    the body in memory; empty when it is in the file
     * @param file    the file of the body, for an item stream, or {@code null}
     * @param contentType the content type the fetcher gave, or {@code null}
     */
    public FetchedResponse(String url, Headers headers, OptionalInt status, byte[] body, FileBodyHandler file,
                    String contentType) {
        this.url = url;
        this.headers = headers;
        this.status = status;
        this.body = body;
        this.file = file;
        this.contentType = contentType;
    }

    /**
     * The content type of an answer: the one a fetcher of a provider gave, or else its {@code Content-Type}.
     *
     * @param response the answer
     * @return the content type, or {@code null} when it has none
     */
    static String contentType(Response response) {
        if (response instanceof FetchedResponse fetched && fetched.contentType != null) {
            return fetched.contentType;
        }
        return response.headers().asMap().entrySet().stream()
                .filter(header -> "content-type".equalsIgnoreCase(header.getKey()))
                .flatMap(header -> header.getValue().stream())
                .findFirst()
                .orElse(null);
    }

    /**
     * Whether the fetch has a status.
     *
     * @return {@code true} when it has one
     */
    boolean hasStatus() {
        return status.isPresent();
    }

    /**
     * The status, or empty.
     *
     * @return the status
     */
    OptionalInt status() {
        return status;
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
        return status.orElse(NO_STATUS);
    }

    @Override
    public byte[] body() {
        return body;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <R> Optional<BodyHandler<R>> bodyHandler() {
        return file == null ? Optional.empty() : Optional.of((BodyHandler<R>) (BodyHandler<?>) file);
    }

    @Override
    public Optional<Response> previousResponse() {
        return Optional.empty();
    }
}
