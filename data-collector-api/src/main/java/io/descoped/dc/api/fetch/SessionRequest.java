package io.descoped.dc.api.fetch;

import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What dc opens a {@link Session} with, once for a journey: the URL the session opens first, and the values of the
 * options the text gives the fetcher, as a {@link FetchRequest} has them (a text is a {@code String}, a whole number a
 * {@code Long}, a boolean a {@code Boolean}, a name the value it holds, and a setting that is not set is {@code null}).
 * An option's value may be a secret: a fetcher never logs one, nor puts it in a message. For a journey that a login of
 * the authorization code grant goes through, the URL is the issuer's authorization endpoint, and the request names the
 * redirect the session catches ({@link #redirect()}).
 */
public final class SessionRequest {

    private final URI url;
    private final Map<String, Object> options;
    private final SessionRedirect redirect;

    /**
     * Creates the request; the options are copied.
     *
     * @param url     the URL the session opens first, absolute
     * @param options the values of the fetcher's options, by their names; a value may be {@code null}
     * @throws NullPointerException if the URL or the options is {@code null}
     */
    public SessionRequest(URI url, Map<String, Object> options) {
        this(url, options, null);
    }

    /**
     * Creates the request of a session that catches a redirect; the options are copied.
     *
     * @param url      the URL the session opens first, absolute
     * @param options  the values of the fetcher's options, by their names; a value may be {@code null}
     * @param redirect the redirect the session catches, or {@code null} for none
     * @throws NullPointerException if the URL or the options is {@code null}
     */
    public SessionRequest(URI url, Map<String, Object> options, SessionRedirect redirect) {
        this.url = Objects.requireNonNull(url, "url");
        this.options = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(options, "options")));
        this.redirect = redirect;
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
     * The redirect the session catches, from its opening on, before it leaves the browser
     * ({@link Session#waitForRedirect}), or empty when it catches none.
     *
     * @return the redirect
     */
    public Optional<SessionRedirect> redirect() {
        return Optional.ofNullable(redirect);
    }

    /**
     * The names of the options and whether it catches a redirect, never the URL, a value or the redirect: each may
     * hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SessionRequest[options=" + options.keySet() + (redirect == null ? "" : ", redirect") + "]";
    }
}
