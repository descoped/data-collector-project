package io.descoped.dc.api.fetch;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * What dc records of the fetch of a piece of content, which the content store writes in its manifest: the fetcher,
 * the correlation ids, the URL of the request and the URL the fetch ended at, the redirects dc followed to it, the
 * status when there is one, the headers sent and given (masked), the content type, how long the fetch took, and what
 * the fetcher reports. The URL is the one the request asked for; when dc followed redirects, the final URL is the last
 * one's, and the status and the headers given are its answer's.
 * <p>
 * A fetch through {@code http} is written as {@code http-info} (its status and headers) beside the metadata; a fetch
 * through any other fetcher as {@code fetch-info} (the fetcher, the final URL, the status when there is one, and what
 * the fetcher reports), with no {@code http-info}.
 *
 * @param fetcher             the name of the fetcher: {@link #HTTP}, or a provider's
 * @param correlationIds      the correlation ids
 * @param url                 the URL of the request, or {@code null}
 * @param finalUrl            the URL the fetch ended at, or {@code null}; dc gives one at another origin than the
 *                            request's by its origin alone ({@code https://host/****}), but for a crawl's request
 * @param redirects           the redirects dc followed from the URL to the final URL, 0 when it followed none
 * @param status              the status, or empty when the fetch has none
 * @param requestHeaders      the headers sent, masked, by name; a name given twice has two values
 * @param responseHeaders     the headers given, masked, by name
 * @param contentType         the content type of the body
 * @param durationNanoSeconds how long the fetch took, in nanoseconds
 * @param details             what the fetcher reports, by name; empty for {@code http}
 * @param kind                the kind of the document of the answer ({@code html}, {@code json}, {@code pdf} and so on,
 *                            as dc decides it), or {@code null} when it is not known
 */
public record FetchInfo(String fetcher, List<UUID> correlationIds, String url, String finalUrl, int redirects,
                        OptionalInt status, Map<String, List<String>> requestHeaders,
                        Map<String, List<String>> responseHeaders, String contentType,
                        long durationNanoSeconds, Map<String, String> details, String kind) {

    /**
     * The name of dc's own fetcher, part of {@code api 1}: the fetcher of every request that names no other.
     */
    public static final String HTTP = "http";

    private static final String OCTET_STREAM = "application/octet-stream";

    /**
     * Creates the record; the correlation ids, the headers and the details are copied, in their order.
     *
     * @param fetcher             the name of the fetcher
     * @param correlationIds      the correlation ids
     * @param url                 the URL of the request, or {@code null}
     * @param finalUrl            the URL the fetch ended at, or {@code null}
     * @param redirects           the redirects dc followed
     * @param status              the status, or empty
     * @param requestHeaders      the headers sent
     * @param responseHeaders     the headers given
     * @param contentType         the content type
     * @param durationNanoSeconds the duration, in nanoseconds
     * @param details             what the fetcher reports
     * @param kind                the kind of the document, or {@code null}
     * @throws NullPointerException     if a part that is not optional is {@code null}
     * @throws IllegalArgumentException if the redirects are fewer than 0
     */
    public FetchInfo {
        Objects.requireNonNull(fetcher, "fetcher");
        if (redirects < 0) {
            throw new IllegalArgumentException("redirects is less than 0");
        }
        correlationIds = List.copyOf(Objects.requireNonNull(correlationIds, "correlationIds"));
        Objects.requireNonNull(status, "status");
        requestHeaders = headers(Objects.requireNonNull(requestHeaders, "requestHeaders"));
        responseHeaders = headers(Objects.requireNonNull(responseHeaders, "responseHeaders"));
        Objects.requireNonNull(contentType, "contentType");
        details = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(details, "details")));
    }

    /**
     * The record of a fetch through {@code http}: its final URL is the request's, and its content type the
     * {@code Content-Type} the source gave, or else {@code application/octet-stream}.
     *
     * @param correlationIds      the correlation ids
     * @param url                 the URL of the request, or {@code null}
     * @param status              the status
     * @param requestHeaders      the headers sent, masked
     * @param responseHeaders     the headers given, masked
     * @param durationNanoSeconds the duration, in nanoseconds
     * @return the record
     */
    public static FetchInfo http(List<UUID> correlationIds, String url, int status,
                                 Map<String, List<String>> requestHeaders, Map<String, List<String>> responseHeaders,
                                 long durationNanoSeconds) {
        List<String> contentType = responseHeaders.getOrDefault("content-type", List.of());
        return new FetchInfo(HTTP, correlationIds, url, url, 0, OptionalInt.of(status), requestHeaders,
                responseHeaders, contentType.isEmpty() ? OCTET_STREAM : contentType.getFirst(), durationNanoSeconds,
                Map.of(), null);
    }

    /**
     * The record with the URL the fetch ended at after the redirects dc followed.
     *
     * @param finalUrl  the URL of the last redirect
     * @param redirects how many redirects were followed
     * @return the record
     */
    public FetchInfo redirected(String finalUrl, int redirects) {
        return new FetchInfo(fetcher, correlationIds, url, finalUrl, redirects, status, requestHeaders,
                responseHeaders, contentType, durationNanoSeconds, details, kind);
    }

    /**
     * The record with the kind of the document of the answer.
     *
     * @param kind the kind, or {@code null}
     * @return the record
     */
    public FetchInfo ofKind(String kind) {
        return new FetchInfo(fetcher, correlationIds, url, finalUrl, redirects, status, requestHeaders,
                responseHeaders, contentType, durationNanoSeconds, details, kind);
    }

    // an unmodifiable copy, in the order given
    private static Map<String, List<String>> headers(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> copy.put(Objects.requireNonNull(name, "a name of the headers"),
                List.copyOf(values)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Whether the fetch went through {@code http}.
     *
     * @return {@code true} for {@code http}
     */
    public boolean isHttp() {
        return HTTP.equals(fetcher);
    }

    /**
     * The fetcher, the status and the content type, never a URL, a header or a detail: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "FetchInfo[fetcher=" + fetcher + ", redirects=" + redirects + ", status="
                + (status.isPresent() ? String.valueOf(status.getAsInt()) : "none") + ", contentType=" + contentType
                + ", details=" + details.keySet() + "]";
    }
}
