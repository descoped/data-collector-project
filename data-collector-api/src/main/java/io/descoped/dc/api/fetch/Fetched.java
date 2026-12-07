package io.descoped.dc.api.fetch;

import java.net.URI;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What a {@link Fetcher} gives for one attempt: the URL it ended at, the status when the source gave one, the headers
 * of the answer, the body, as bytes or in a file, its content type, and what the fetcher reports of the fetch, which
 * dc writes in the manifest of what it stores ({@link FetchInfo#details()}).
 * <p>
 * A fetch without a status is a success: {@code accept} and {@code retry while} of the text, and dc's rules for a busy
 * source and for a {@code 401}, act only on a fetch with one. A fetch that fails throws.
 * <p>
 * The body is the document itself: a fetcher decodes the content coding of what it read, which dc does only for its own
 * {@code http}. dc holds it to the most of a body ({@code data.collector.http.max-body-bytes}, or
 * {@code max-stream-bytes} for an item stream).
 * <p>
 * A body in a file is handed to dc with the answer: dc reads it, moves what it needs, and deletes the file when it is
 * done with it. The file is one only its owner can read.
 */
public final class Fetched {

    private final URI finalUrl;
    private final OptionalInt status;
    private final Map<String, List<String>> headers;
    private final String contentType;
    private final byte[] bytes;
    private final Path file;
    private final Map<String, String> details;

    private Fetched(URI finalUrl, OptionalInt status, Map<String, List<String>> headers, String contentType,
                    byte[] bytes, Path file, Map<String, String> details) {
        this.finalUrl = Objects.requireNonNull(finalUrl, "finalUrl");
        this.status = Objects.requireNonNull(status, "status");
        Map<String, List<String>> copy = new LinkedHashMap<>();
        Objects.requireNonNull(headers, "headers").forEach((name, values) -> copy.put(Objects.requireNonNull(name,
                "name"), List.copyOf(values)));
        this.headers = Collections.unmodifiableMap(copy);
        this.contentType = contentType;
        this.bytes = bytes;
        this.file = file;
        this.details = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(details, "details")));
        this.details.forEach((name, value) -> {
            Objects.requireNonNull(name, "a name of the details");
            Objects.requireNonNull(value, "a value of the details");
        });
    }

    /**
     * What was fetched, with its body as bytes.
     *
     * @param finalUrl    the URL the fetch ended at
     * @param status      the status the source gave, or empty when it gave none
     * @param headers     the headers of the answer by name; a name given twice has two values
     * @param contentType the content type of the body, or {@code null} when the fetcher does not know it: dc then takes
     *                    the {@code Content-Type} of the headers, or else {@code application/octet-stream}
     * @param body        the bytes of the body, which are copied
     * @param details     what the fetcher reports of the fetch, by name, which the manifest records as text
     * @return what was fetched
     * @throws NullPointerException if a part that is not optional is {@code null}, or a map holds {@code null}
     */
    public static Fetched bytes(URI finalUrl, OptionalInt status, Map<String, List<String>> headers,
                                String contentType, byte[] body, Map<String, String> details) {
        return new Fetched(finalUrl, status, headers, contentType, Objects.requireNonNull(body, "body").clone(), null,
                details);
    }

    /**
     * What was fetched, with its body in a file that is handed to dc.
     *
     * @param finalUrl    the URL the fetch ended at
     * @param status      the status the source gave, or empty when it gave none
     * @param headers     the headers of the answer by name; a name given twice has two values
     * @param contentType the content type of the body, or {@code null} when the fetcher does not know it
     * @param body        the file of the body, which dc deletes when it is done with it
     * @param details     what the fetcher reports of the fetch, by name
     * @return what was fetched
     * @throws NullPointerException if a part that is not optional is {@code null}, or a map holds {@code null}
     */
    public static Fetched file(URI finalUrl, OptionalInt status, Map<String, List<String>> headers,
                               String contentType, Path body, Map<String, String> details) {
        return new Fetched(finalUrl, status, headers, contentType, null, Objects.requireNonNull(body, "body"),
                details);
    }

    /**
     * The URL the fetch ended at: the request's, or the one a page's script led to; a fetcher follows no redirect.
     *
     * @return the URL
     */
    public URI finalUrl() {
        return finalUrl;
    }

    /**
     * The status the source gave.
     *
     * @return the status, or empty when the fetch has none
     */
    public OptionalInt status() {
        return status;
    }

    /**
     * The headers of the answer.
     *
     * @return an unmodifiable map
     */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /**
     * The content type of the body, as the fetcher knows it.
     *
     * @return the content type, or empty when the fetcher does not know it
     */
    public Optional<String> contentType() {
        return Optional.ofNullable(contentType);
    }

    /**
     * The bytes of the body, when it is not in a file.
     *
     * @return a copy of the bytes, or empty when the body is in a file
     */
    public Optional<byte[]> bytes() {
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }

    /**
     * The file of the body, when it is in one.
     *
     * @return the file, or empty when the body is bytes
     */
    public Optional<Path> file() {
        return Optional.ofNullable(file);
    }

    /**
     * What the fetcher reports of the fetch, by name, in the order it gave them.
     *
     * @return an unmodifiable map
     */
    public Map<String, String> details() {
        return details;
    }

    /**
     * The status, the content type, the names of the headers and of the details, and where the body is, never the URL
     * or a value: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Fetched[status=" + (status.isPresent() ? String.valueOf(status.getAsInt()) : "none")
                + ", contentType=" + contentType + ", headers=" + headers.keySet() + ", body="
                + (bytes != null ? bytes.length + " bytes" : "a file") + ", details=" + details.keySet() + "]";
    }
}
