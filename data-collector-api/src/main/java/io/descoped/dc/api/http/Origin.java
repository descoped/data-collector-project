package io.descoped.dc.api.http;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;

/**
 * The origin of a URL: its scheme, its host and its port, as the web compares them. Two URLs are of one origin when
 * the three are the same; the scheme and the host are compared without regard to case, and a URL that names no port
 * has the scheme's own ({@code 80} for {@code http}, {@code 443} for {@code https}). The credentials of a source, its
 * headers, a login's and its signer's, go only to the origins they are for.
 *
 * @param scheme the scheme, {@code http} or {@code https}, in lower case
 * @param host   the host, in lower case
 * @param port   the port, from 1
 */
public record Origin(String scheme, String host, int port) {

    private static final String HTTP = "http";
    private static final String HTTPS = "https";
    private static final int HTTP_PORT = 80;
    private static final int HTTPS_PORT = 443;

    /**
     * Creates an origin.
     *
     * @param scheme the scheme, {@code http} or {@code https}
     * @param host   the host
     * @param port   the port
     * @throws NullPointerException     if the scheme or the host is {@code null}
     * @throws IllegalArgumentException if the scheme is not {@code http} or {@code https}, the host is blank, or the
     *                                  port is not from 1 to 65535
     */
    public Origin {
        scheme = Objects.requireNonNull(scheme, "scheme").toLowerCase(Locale.ROOT);
        host = Objects.requireNonNull(host, "host").toLowerCase(Locale.ROOT);
        if (!HTTP.equals(scheme) && !HTTPS.equals(scheme)) {
            throw new IllegalArgumentException("the scheme of an origin is http or https");
        }
        if (host.isBlank()) {
            throw new IllegalArgumentException("the host of an origin is blank");
        }
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("the port of an origin is not from 1 to 65535");
        }
    }

    /**
     * The origin of a URL.
     *
     * @param url the URL, or {@code null}
     * @return its origin, or {@code null} when it is not an absolute {@code http} or {@code https} URL with a host
     */
    public static Origin of(String url) {
        URI uri = uri(url);
        if (uri == null) {
            return null;
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port < 0) {
            port = HTTPS.equals(scheme) ? HTTPS_PORT : HTTP_PORT;
        }
        try {
            return new Origin(scheme, uri.getHost(), port);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * Whether a text is an origin and nothing more: an {@code http} or {@code https} URL with a host and an optional
     * port, and no user, path (but {@code /}), query or fragment.
     *
     * @param text the text, or {@code null}
     * @return {@code true} when it is one
     */
    public static boolean isOrigin(String text) {
        URI uri = uri(text);
        return uri != null && of(text) != null && uri.getRawUserInfo() == null
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                && uri.getRawQuery() == null && uri.getRawFragment() == null;
    }

    // an absolute http or https URI with a host, or null
    private static URI uri(String url) {
        if (url == null) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException _) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null || !(HTTP.equalsIgnoreCase(scheme)
                || HTTPS.equalsIgnoreCase(scheme))) {
            return null;
        }
        return uri;
    }

    /**
     * The origin as a URL writes it: {@code https://api.example.no}, the port only when it is not the scheme's own.
     *
     * @return the text
     */
    @Override
    public String toString() {
        boolean own = HTTPS.equals(scheme) ? port == HTTPS_PORT : port == HTTP_PORT;
        return scheme + "://" + host + (own ? "" : ":" + port);
    }
}
