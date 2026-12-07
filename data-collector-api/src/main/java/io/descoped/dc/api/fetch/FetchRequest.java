package io.descoped.dc.api.fetch;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One attempt of a request, as dc gives it to a {@link Fetcher}: its method, its URL, every header dc sends with it
 * (the source's, its own and those dc adds, as far as they go to the origin of its URL), the bytes of its
 * body, the values of the options the text gives the fetcher, and which attempt of the request it is.
 * <p>
 * The values of the options are those the text gives, by their names: a text is a {@code String}, a whole number a
 * {@code Long}, a boolean a {@code Boolean}, a name the value it holds, and a setting that is not set is
 * {@code null}. An option the text does not give is not in the map. A header's value and an option's may be a secret:
 * a fetcher never logs one, nor puts it in a message.
 */
public final class FetchRequest {

    private final String method;
    private final URI url;
    private final Map<String, List<String>> headers;
    private final byte[] body;
    private final Map<String, Object> options;
    private final int attempt;

    /**
     * Creates the request; the headers, the body and the options are copied.
     *
     * @param method  the method, in capitals: {@code GET}, {@code POST}, {@code PUT} or {@code DELETE}
     * @param url     the URL
     * @param headers the headers by name, in the order they are sent; a name sent twice has two values
     * @param body    the bytes of the body; empty for a request without one
     * @param options the values of the fetcher's options, by their names; a value may be {@code null}
     * @param attempt which attempt of the request this is, from 1
     * @throws NullPointerException     if the method, the URL, the headers, the body or the options is {@code null}, or
     *                                  a header holds {@code null}
     * @throws IllegalArgumentException if the attempt is less than 1
     */
    public FetchRequest(String method, URI url, Map<String, List<String>> headers, byte[] body,
                        Map<String, Object> options, int attempt) {
        this.method = Objects.requireNonNull(method, "method");
        this.url = Objects.requireNonNull(url, "url");
        Map<String, List<String>> copy = new LinkedHashMap<>();
        Objects.requireNonNull(headers, "headers").forEach((name, values) -> copy.put(Objects.requireNonNull(name,
                "name"), List.copyOf(values)));
        this.headers = Collections.unmodifiableMap(copy);
        this.body = Objects.requireNonNull(body, "body").clone();
        this.options = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(options, "options")));
        if (attempt < 1) {
            throw new IllegalArgumentException("an attempt counts from 1");
        }
        this.attempt = attempt;
    }

    /**
     * The method, in capitals: {@code GET}, {@code POST}, {@code PUT} or {@code DELETE}.
     *
     * @return the method
     */
    public String method() {
        return method;
    }

    /**
     * The URL, filled in.
     *
     * @return the URL
     */
    public URI url() {
        return url;
    }

    /**
     * The headers by name, in the order dc sends them: the request's own {@code header} lines, its body's
     * {@code Content-Type} and those dc adds where the text sets none ({@code User-Agent}, {@code Accept} and
     * {@code Accept-Language}; no {@code Accept-Encoding}, as a fetcher negotiates and decodes its own coding),
     * never the source's or the worker's headers, a login's or a signature, and none that is
     * secret. A fetcher sends them only to the origin of the request's URL, never to a
     * sub-resource on another origin, and follows no redirect.
     *
     * @return an unmodifiable map
     */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /**
     * The bytes of the body; empty for a request without one.
     *
     * @return a copy of the bytes
     */
    public byte[] body() {
        return body.clone();
    }

    /**
     * The values of the options the text gives the fetcher, by their names.
     *
     * @return an unmodifiable map, which may hold {@code null}
     */
    public Map<String, Object> options() {
        return options;
    }

    /**
     * Which attempt of the request this is: 1 for the first, 2 for the one after a failure, and so on.
     *
     * @return the attempt
     */
    public int attempt() {
        return attempt;
    }

    /**
     * The method, the names of the headers and of the options, the length of the body and the attempt, never the URL,
     * a value of a header or of an option, or the body: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "FetchRequest[method=" + method + ", headers=" + headers.keySet() + ", body=" + body.length
                + " bytes, options=" + options.keySet() + ", attempt=" + attempt + "]";
    }
}
