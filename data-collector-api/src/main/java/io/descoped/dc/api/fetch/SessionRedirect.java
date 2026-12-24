package io.descoped.dc.api.fetch;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/**
 * The redirect a {@link Session} catches for a login of the authorization code grant: the issuer's authorization
 * response (RFC 6749 4.1.2), a navigation of a document of the session to the client's redirect URI, with the
 * response's parameters added to its query, among them the request's {@code state}. The session stops it before it
 * leaves the browser, so the code goes nowhere but to dc, and gives dc its URL ({@link Session#waitForRedirect}).
 * <p>
 * dc pushes the authorization request to the issuer (RFC 9126), so the {@code state} is never in the browser before
 * the issuer's redirect carries it: a page that learns what a person types cannot make a URL the session would catch.
 * A session catches only a {@code GET} of a document whose URL starts with the redirect URI and whose query has the
 * state; it fails every other request it is shown for, and shows dc none of them.
 *
 * @param uri   the client's redirect URI, absolute, without a fragment
 * @param state the state of the request, which the query of the redirect carries; secret, never logged or shown
 */
public record SessionRedirect(URI uri, String state) {

    /**
     * Creates the redirect.
     *
     * @param uri   the redirect URI
     * @param state the state
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the URI is not absolute or has a fragment, or the state is empty or holds
     *                                  what a query would encode
     */
    public SessionRedirect {
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(state, "state");
        if (!uri.isAbsolute() || uri.getHost() == null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("A redirect URI is absolute, with a host and without a fragment");
        }
        if (state.isEmpty() || !state.chars().allMatch(c -> c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z'
                || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '.' || c == '~')) {
            throw new IllegalArgumentException("A state contains only characters that a query never encodes");
        }
    }

    /**
     * Whether a URL is the redirect: the redirect URI's scheme, host, port and path, its own query first when it has
     * one, and a query whose parameter {@code state} is the request's, once.
     *
     * @param url the URL a document of the session goes to
     * @return {@code true} when it is the redirect
     */
    public boolean isIt(URI url) {
        if (url == null || !url.isAbsolute() || url.getRawPath() == null || url.getRawQuery() == null) {
            return false;
        }
        if (!uri.getScheme().equalsIgnoreCase(url.getScheme()) || uri.getHost() == null || url.getHost() == null
                || !uri.getHost().equalsIgnoreCase(url.getHost()) || port(uri) != port(url)
                || !path(uri).equals(path(url))) {
            return false;
        }
        String query = url.getRawQuery();
        String own = uri.getRawQuery();
        if (own != null && !(query.equals(own) || query.startsWith(own + "&"))) {
            return false;
        }
        int states = 0;
        boolean ours = false;
        for (String pair : query.split("&", -1)) {
            if (pair.startsWith("state=")) {
                states++;
                ours = pair.substring("state=".length()).equals(state);
            }
        }
        return states == 1 && ours;
    }

    private static int port(URI url) {
        if (url.getPort() >= 0) {
            return url.getPort();
        }
        if ("https".equalsIgnoreCase(url.getScheme())) {
            return 443;
        }
        return "http".equalsIgnoreCase(url.getScheme()) ? 80 : -1;
    }

    private static String path(URI url) {
        String path = url.getRawPath();
        return path == null || path.isEmpty() ? "/" : path;
    }

    /**
     * The redirect as a pattern of URLs, as Chromium's DevTools protocol matches one ({@code Fetch.enable}): the
     * redirect URI as a browser writes it (its scheme and host in lower case, without a default port, its path
     * {@code /} when it has none), its {@code *}, {@code ?} and {@code \} escaped, then any text, then the state's
     * parameter, then any text. A URL it matches is then checked with {@link #isIt}.
     *
     * @return the pattern
     */
    public String pattern() {
        int port = uri.getPort();
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        boolean usual = port < 0 || port == 443 && scheme.equals("https") || port == 80 && scheme.equals("http");
        String written = uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT)
                + (usual ? "" : ":" + port) + path(uri) + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        String escaped = written.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?");
        return escaped + "*state=" + state + "*";
    }

    /**
     * Nothing of the redirect: the state is secret, and the URI may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "SessionRedirect[]";
    }
}
