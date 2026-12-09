package io.descoped.dc.application.controller;

import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import io.undertow.util.Methods;
import io.undertow.util.StatusCodes;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What a {@link CORSHandler} allows, and how it answers a preflight.
 *
 * @param origins         the allowed origins, each matched against the whole {@code Origin} header
 * @param credentials     whether credentials are allowed
 * @param preflightStatus the status code of a preflight answer
 * @param maxAge          how long a preflight answer may be cached, in seconds; not -1
 * @param methods         the allowed methods
 * @param headers         the allowed headers
 */
public record CorsPolicy(List<Pattern> origins, boolean credentials, int preflightStatus, long maxAge,
                         Set<String> methods, Set<String> headers) {

    private static final long DEFAULT_MAX_AGE = 864000; // 10 days

    private static final Set<HttpString> DEFAULT_ALLOW_METHODS = Set.of(
            Methods.DELETE, Methods.GET, Methods.HEAD, Methods.OPTIONS, Methods.PATCH, Methods.POST, Methods.PUT);

    private static final Set<HttpString> DEFAULT_ALLOW_HEADERS = Set.of(
            Headers.AUTHORIZATION, Headers.CONTENT_TYPE, Headers.RANGE);

    /**
     * Checks the policy.
     *
     * @throws IllegalStateException if {@code maxAge} is -1
     */
    public CorsPolicy {
        if (maxAge == -1) {
            throw new IllegalStateException("maxAge cannot be -1 due to potential memory leak vulnerabilities.");
        }
    }

    /**
     * A policy that allows the given origins, with no credentials, a preflight answered 204 and cached for 10 days,
     * and the default methods (DELETE, GET, HEAD, OPTIONS, PATCH, POST and PUT) and headers (Authorization,
     * Content-Type and Range).
     *
     * @param origins the allowed origins
     * @return the policy
     */
    public static CorsPolicy of(List<Pattern> origins) {
        return new CorsPolicy(origins, false, StatusCodes.NO_CONTENT, DEFAULT_MAX_AGE,
                DEFAULT_ALLOW_METHODS.stream().map(HttpString::toString).collect(Collectors.toSet()),
                DEFAULT_ALLOW_HEADERS.stream().map(HttpString::toString).collect(Collectors.toSet()));
    }
}
