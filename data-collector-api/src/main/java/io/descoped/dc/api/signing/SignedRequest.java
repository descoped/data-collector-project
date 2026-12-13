package io.descoped.dc.api.signing;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A request as it will be sent, for a {@link RequestSigner}: its method, its URL, every header it sends (the source's,
 * its login's, its own and those dc adds), and the bytes of its body.
 */
public final class SignedRequest {

    private final String method;
    private final URI url;
    private final Map<String, List<String>> headers;
    private final byte[] body;

    /**
     * Creates the request; the headers and the body are copied.
     *
     * @param method  the method, such as {@code GET}
     * @param url     the URL
     * @param headers the headers by name, in the order they are sent; a name sent twice has two values
     * @param body    the bytes of the body; empty for a request without one
     * @throws NullPointerException if any of them is {@code null}, or a header holds {@code null}
     */
    public SignedRequest(String method, URI url, Map<String, List<String>> headers, byte[] body) {
        this.method = Objects.requireNonNull(method, "method");
        this.url = Objects.requireNonNull(url, "url");
        Map<String, List<String>> copy = new LinkedHashMap<>();
        Objects.requireNonNull(headers, "headers").forEach((name, values) -> copy.put(Objects.requireNonNull(name,
                "name"), List.copyOf(values)));
        this.headers = Collections.unmodifiableMap(copy);
        this.body = Objects.requireNonNull(body, "body").clone();
    }

    /**
     * The method, in capitals: {@code GET}, {@code HEAD}, {@code POST}, {@code PUT} or {@code DELETE}.
     *
     * @return the method
     */
    public String method() {
        return method;
    }

    /**
     * The URL, filled in, as it is sent.
     *
     * @return the URL
     */
    public URI url() {
        return url;
    }

    /**
     * The headers by name, in the order they are sent.
     *
     * @return an unmodifiable map
     */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /**
     * The bytes of the body, as they are sent; empty for a request without one.
     *
     * @return a copy of the bytes
     */
    public byte[] body() {
        return body.clone();
    }

    /**
     * The method and the names of the headers, never the URL, a header's value or the body: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SignedRequest[method=" + method + ", headers=" + headers.keySet() + ", body=" + body.length
                + " bytes]";
    }
}
