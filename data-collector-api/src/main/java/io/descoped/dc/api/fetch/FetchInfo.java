package io.descoped.dc.api.fetch;

import io.descoped.dc.api.CorrelationIds;
import io.descoped.dc.api.http.Headers;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * What dc records of the fetch of a piece of content, which the content store writes in its manifest: the fetcher,
 * the correlation ids, the URL of the request and the URL the fetch ended at, the status when there is one, the
 * headers sent and given (masked), the content type, how long the fetch took, and what the fetcher reports.
 * <p>
 * A fetch through {@code http} is written as {@code http-info} (its status and headers) beside the metadata; a fetch
 * through any other fetcher as {@code fetch-info} (the fetcher, the final URL, the status when there is one, and what
 * the fetcher reports), with no {@code http-info}.
 *
 * @param fetcher             the name of the fetcher: {@link #HTTP}, or a provider's
 * @param correlationIds      the correlation ids
 * @param url                 the URL of the request, or {@code null}
 * @param finalUrl            the URL the fetch ended at, or {@code null}
 * @param status              the status, or empty when the fetch has none
 * @param requestHeaders      the headers sent, masked
 * @param responseHeaders     the headers given, masked
 * @param contentType         the content type of the body
 * @param durationNanoSeconds how long the fetch took, in nanoseconds
 * @param details             what the fetcher reports, by name; empty for {@code http}
 */
public record FetchInfo(String fetcher, CorrelationIds correlationIds, String url, String finalUrl,
                        OptionalInt status, Headers requestHeaders, Headers responseHeaders, String contentType,
                        long durationNanoSeconds, Map<String, String> details) {

    /**
     * The name of dc's own fetcher, part of {@code api 1}: the fetcher of every request that names no other.
     */
    public static final String HTTP = "http";

    private static final String OCTET_STREAM = "application/octet-stream";

    /**
     * Creates the record; the details are copied.
     *
     * @param fetcher             the name of the fetcher
     * @param correlationIds      the correlation ids
     * @param url                 the URL of the request, or {@code null}
     * @param finalUrl            the URL the fetch ended at, or {@code null}
     * @param status              the status, or empty
     * @param requestHeaders      the headers sent
     * @param responseHeaders     the headers given
     * @param contentType         the content type
     * @param durationNanoSeconds the duration, in nanoseconds
     * @param details             what the fetcher reports
     * @throws NullPointerException if a part that is not optional is {@code null}
     */
    public FetchInfo {
        Objects.requireNonNull(fetcher, "fetcher");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(requestHeaders, "requestHeaders");
        Objects.requireNonNull(responseHeaders, "responseHeaders");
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
    public static FetchInfo http(CorrelationIds correlationIds, String url, int status, Headers requestHeaders,
                                 Headers responseHeaders, long durationNanoSeconds) {
        return new FetchInfo(HTTP, correlationIds, url, url, OptionalInt.of(status), requestHeaders, responseHeaders,
                responseHeaders.firstValue("content-type").orElse(OCTET_STREAM), durationNanoSeconds, Map.of());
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
        return "FetchInfo[fetcher=" + fetcher + ", status=" + (status.isPresent() ? String.valueOf(status.getAsInt())
                : "none") + ", contentType=" + contentType + ", details=" + details.keySet() + "]";
    }
}
