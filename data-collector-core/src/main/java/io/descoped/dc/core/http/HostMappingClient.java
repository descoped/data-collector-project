package io.descoped.dc.core.http;

import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpRequest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * A {@link Client} that sends a request for one origin to another base URL, as the setting
 * {@code data.collector.http.hostMapping} says. Tests run specifications with absolute production hosts against a
 * recorded source this way, and a runner can be given the same mapping as data. The request is rewritten just before
 * it is sent, so the manifest keeps the URL the specification asked for. A redirect the mapped server answers is
 * followed as the client is configured, and is not mapped.
 */
public final class HostMappingClient implements Client {

    static final String SETTING = "data.collector.http.hostMapping";
    private static final Logger LOG = LoggerFactory.getLogger(HostMappingClient.class);

    private final Client delegate;
    // origin (scheme://host[:port], lower case, default port left out) to the base URL that replaces it
    private final Map<String, URI> mapping;

    private HostMappingClient(Client delegate, Map<String, URI> mapping) {
        this.delegate = delegate;
        this.mapping = mapping;
    }

    /**
     * Wraps a client, or returns it as it is when the mapping is empty.
     *
     * @param delegate the client that sends
     * @param mapping  the setting: {@code origin=baseURL} pairs separated by {@code ;}, such as
     *                 {@code https://data.brreg.no=http://localhost:9999/recorded/brreg}
     * @return the client
     * @throws IllegalArgumentException when a pair is not two absolute URLs, or the origin has a path
     */
    public static Client of(Client delegate, String mapping) {
        Objects.requireNonNull(delegate);
        Map<String, URI> parsed = parse(mapping);
        if (parsed.isEmpty()) {
            return delegate;
        }
        // every header goes with a mapped request, credentials too: a mapping set by mistake must be visible (no values)
        LOG.warn("{} is set: requests for {} origin(s) go to another host", SETTING, parsed.size());
        return new HostMappingClient(delegate, parsed);
    }

    static Map<String, URI> parse(String mapping) {
        Map<String, URI> parsed = new LinkedHashMap<>();
        if (mapping == null || mapping.isBlank()) {
            return parsed;
        }
        // the messages name the pair by its number, never by its value: configuration values stay out of exceptions
        String[] pairs = mapping.split(";");
        for (int i = 0; i < pairs.length; i++) {
            String pair = pairs[i];
            if (pair.isBlank()) {
                continue;
            }
            int separator = pair.indexOf('=');
            if (separator < 0) {
                throw new IllegalArgumentException(SETTING + ": pair " + (i + 1) + " is not origin=baseURL");
            }
            URI origin = absolute(pair.substring(0, separator).strip(), i);
            URI base = absolute(pair.substring(separator + 1).strip(), i);
            if (origin.getRawPath() != null && !origin.getRawPath().isEmpty() && !"/".equals(origin.getRawPath())) {
                throw new IllegalArgumentException(SETTING + ": pair " + (i + 1) + " has an origin with a path");
            }
            if (origin.getRawQuery() != null || base.getRawQuery() != null) {
                throw new IllegalArgumentException(SETTING + ": pair " + (i + 1) + " has a query");
            }
            if (parsed.putIfAbsent(origin(origin), base) != null) {
                throw new IllegalArgumentException(SETTING + ": pair " + (i + 1) + " repeats an origin");
            }
        }
        return parsed;
    }

    private static URI absolute(String value, int index) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException _) {
            throw new IllegalArgumentException(SETTING + ": pair " + (index + 1) + " has a URL that does not parse");
        }
        if (!uri.isAbsolute() || uri.getHost() == null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException(SETTING + ": pair " + (index + 1) + " has a URL that is not absolute http or https");
        }
        return uri;
    }

    static String origin(URI uri) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = port == -1 || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }

    // the request with its scheme, host and port replaced by the base URL, the base's path put before its own
    Request map(Request request) {
        HttpRequest httpRequest = (HttpRequest) request.getDelegate();
        URI uri = httpRequest.uri();
        URI base = mapping.get(origin(uri));
        if (base == null) {
            return request;
        }
        String basePath = base.getRawPath() == null ? "" : base.getRawPath();
        int end = basePath.length();
        while (end > 0 && basePath.charAt(end - 1) == '/') {
            end--;
        }
        basePath = basePath.substring(0, end);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        URI mapped = URI.create(origin(base) + basePath + path + query);
        return HttpRequestDelegate.of(HttpRequest.newBuilder(httpRequest, (name, value) -> true).uri(mapped).build());
    }

    @Override
    public Version version() {
        return delegate.version();
    }

    @Override
    public Response send(Request request) {
        return delegate.send(map(request));
    }

    @Override
    public <R> Response send(Request request, BodyHandler<R> bodyHandler) {
        return delegate.send(map(request), bodyHandler);
    }

    @Override
    public CompletableFuture<Response> sendAsync(Request request) {
        return delegate.sendAsync(map(request));
    }

    @Override
    public <R> CompletableFuture<Response> sendAsync(Request request, BodyHandler<R> bodyHandler) {
        return delegate.sendAsync(map(request), bodyHandler);
    }

    @Override
    public Object getDelegate() {
        return delegate.getDelegate();
    }

    @Override
    public void close() {
        delegate.close();
    }
}
