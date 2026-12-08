package io.descoped.dc.api.fetch;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * What dc opens a {@link Session} with, once for a journey: the URL the session opens first, and the values of the
 * options the text gives the fetcher, as a {@link FetchRequest} has them (a text is a {@code String}, a whole number a
 * {@code Long}, a boolean a {@code Boolean}, a name the value it holds, and a setting that is not set is {@code null}).
 * An option's value may be a secret: a fetcher never logs one, nor puts it in a message.
 */
public final class SessionRequest {

    private final URI url;
    private final Map<String, Object> options;

    /**
     * Creates the request; the options are copied.
     *
     * @param url     the URL the session opens first, absolute
     * @param options the values of the fetcher's options, by their names; a value may be {@code null}
     * @throws NullPointerException if the URL or the options is {@code null}
     */
    public SessionRequest(URI url, Map<String, Object> options) {
        this.url = Objects.requireNonNull(url, "url");
        this.options = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(options, "options")));
    }

    /**
     * The URL the session opens first, filled in.
     *
     * @return the URL
     */
    public URI url() {
        return url;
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
     * The names of the options, never the URL or a value: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SessionRequest[options=" + options.keySet() + "]";
    }
}
