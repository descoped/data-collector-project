package io.descoped.dc.core.auth;

import io.descoped.dc.api.plan.Origin;
import io.descoped.dc.core.engine.LoginSessions;
import io.descoped.dc.core.value.WipedText;

import java.net.HttpCookie;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The cookies of a login by requests: what the {@code Set-Cookie} of its own responses on its origins set (Q-A0-16), a
 * part of its session. They are kept in memory for the run only, never stored, never logged (a {@code Cookie} and a
 * {@code Set-Cookie} are masked wherever a run masks a secret header), and go where both the cookie's own rules
 * (RFC 6265: {@code Domain}, {@code Path}, {@code Secure}, {@code Max-Age} or {@code Expires}) and the login's origins
 * allow, the stricter of the two:
 * <ul>
 *     <li>a {@code Set-Cookie} is taken only from an answer to a request to one of the login's origins; a cookie whose
 *     {@code Domain} the host of that request is not in is dropped, and one without {@code Domain} goes back to that
 *     host alone;</li>
 *     <li>a cookie goes with a request only to one of the login's origins, whose host its domain matches and whose
 *     path its path matches; a {@code Secure} cookie only over {@code https}; never one that expired;</li>
 *     <li>a cookie of the same name, domain and path replaces the one before, and one that expires at once
 *     ({@code Max-Age=0}, an {@code Expires} past) removes it.</li>
 * </ul>
 * The earliest end of a cookie is an end of the session: the login is renewed before it, as before its token's.
 * <p>
 * A login from a journey has the cookies its browser holds when the journey's steps in the browser end
 * ({@link #held}), each as the browser holds it, for a host alone or for a domain, and goes where the same rules allow.
 */
final class LoginCookies implements LoginSessions.Cookies {

    private final Predicate<String> origins;
    private final List<Cookie> cookies = new ArrayList<>();

    /**
     * The cookies of a login.
     *
     * @param origins whether a URL goes to one of the login's origins
     */
    LoginCookies(Predicate<String> origins) {
        this.origins = origins;
    }

    /**
     * Takes the cookies the answer to a request of the login sets, when the request went to one of its origins.
     *
     * @param url     the URL of the request
     * @param headers the {@code Set-Cookie} headers of the answer
     * @param now     the time now
     */
    @Override
    public synchronized void take(String url, List<String> headers, Instant now) {
        if (headers.isEmpty() || !origins.test(url)) {
            return;
        }
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        for (String header : headers) {
            List<HttpCookie> parsed;
            try {
                parsed = HttpCookie.parse(header);
            } catch (IllegalArgumentException _) {
                // not a cookie: dropped, and never shown
                continue;
            }
            for (HttpCookie cookie : parsed) {
                take(cookie, host, uri.getRawPath(), now);
            }
        }
    }

    /**
     * Takes the cookies a browser holds, as a session gives them: a domain with a leading dot is a cookie of the domain,
     * one without of that host alone, as the browser writes them. A cookie whose host or domain is not that of one of
     * the login's origins is dropped, as is one without a name or a domain; a path that is not one is {@code /}.
     *
     * @param held    the cookies
     * @param origins the login's origins, as URLs
     * @param now     the time now
     */
    synchronized void held(List<HttpCookie> held, List<URI> origins, Instant now) {
        for (HttpCookie cookie : held) {
            String written = cookie.getDomain() == null ? "" : cookie.getDomain().toLowerCase(Locale.ROOT);
            boolean hostOnly = !written.startsWith(".");
            String domain = strip(written);
            if (domain.isEmpty() || cookie.getName() == null || cookie.getName().isEmpty()
                    || !ofAnOrigin(origins, hostOnly, domain)) {
                continue;
            }
            String path = cookie.getPath() != null && cookie.getPath().startsWith("/") ? cookie.getPath() : "/";
            store(new Cookie(cookie.getName(), cookie.getValue() == null ? "" : cookie.getValue(), domain, hostOnly,
                    path, cookie.getSecure(), expires(cookie, now)), now);
        }
    }

    // whether a cookie of a domain, or of a host alone, belongs to one of the origins
    private static boolean ofAnOrigin(List<URI> origins, boolean hostOnly, String domain) {
        return origins.stream().map(URI::getHost).filter(Objects::nonNull)
                .map(host -> host.toLowerCase(Locale.ROOT))
                .anyMatch(host -> hostOnly ? host.equals(domain) : domainMatches(host, domain));
    }

    private void take(HttpCookie cookie, String host, String requestPath, Instant now) {
        // the login's origins are the real boundary: a cookie goes nowhere else, whatever its Domain says, so a
        // Domain of a public suffix (Domain=no) is harmless here and needs no list of public suffixes
        String domain = cookie.getDomain() == null ? null : strip(cookie.getDomain().toLowerCase(Locale.ROOT));
        if (domain != null && !domainMatches(host, domain)) {
            return;
        }
        String path = cookie.getPath() != null && cookie.getPath().startsWith("/") ? cookie.getPath()
                : defaultPath(requestPath);
        store(new Cookie(cookie.getName(), cookie.getValue(), domain == null ? host : domain, domain == null, path,
                cookie.getSecure(), expires(cookie, now)), now);
    }

    // when a cookie expires, from its Max-Age (or Expires, which HttpCookie reads as one), or null for the run
    private static Instant expires(HttpCookie cookie, Instant now) {
        long maxAge = cookie.getMaxAge();
        return maxAge < 0 ? null : now.plus(Duration.ofSeconds(maxAge));
    }

    // a cookie replaces the kept one of the same name, domain and path, and is kept only while it has not expired, so
    // one that expires at once removes the one before
    private void store(Cookie taken, Instant now) {
        cookies.removeIf(kept -> kept.name().equals(taken.name()) && kept.domain().equals(taken.domain())
                && kept.path().equals(taken.path()));
        if (taken.expires() == null || taken.expires().isAfter(now)) {
            cookies.add(taken);
        }
    }

    /**
     * The cookies that go with a request, as one {@code Cookie} header, the longest paths first.
     *
     * @param url the URL of the request
     * @param now the time now
     * @return the header's value, or {@code null} when none goes
     */
    @Override
    public synchronized String header(String url, Instant now) {
        if (cookies.isEmpty() || !origins.test(url)) {
            return null;
        }
        URI uri = URI.create(url);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        List<Cookie> going = cookies.stream()
                .filter(cookie -> cookie.expires() == null || cookie.expires().isAfter(now))
                .filter(cookie -> cookie.hostOnly() ? host.equals(cookie.domain())
                        : domainMatches(host, cookie.domain()))
                .filter(cookie -> pathMatches(path, cookie.path()))
                .filter(cookie -> https || !cookie.secure())
                .sorted(Comparator.comparingInt((Cookie cookie) -> cookie.path().length()).reversed())
                .toList();
        if (going.isEmpty()) {
            return null;
        }
        // put together in a text that is wiped: a StringBuilder would leave each array it outgrows as it is
        try (WipedText header = new WipedText()) {
            for (Cookie cookie : going) {
                if (!header.view().isEmpty()) {
                    header.append("; ");
                }
                header.append(cookie.name()).append('=').append(cookie.value());
            }
            return header.text();
        }
    }

    /**
     * When the first of the cookies ends, or {@code null} when none ends in the run.
     *
     * @return the time
     */
    synchronized Instant earliestEnd() {
        return cookies.stream().map(Cookie::expires).filter(Objects::nonNull).min(Comparator.naturalOrder())
                .orElse(null);
    }

    /**
     * A copy of the cookies, for the session a login gives.
     *
     * @return the copy
     */
    synchronized LoginCookies copy() {
        LoginCookies copy = new LoginCookies(origins);
        copy.cookies.addAll(cookies);
        return copy;
    }

    /**
     * Whether the login has no cookie.
     *
     * @return {@code true} when it has none
     */
    synchronized boolean isEmpty() {
        return cookies.isEmpty();
    }

    // RFC 6265 5.1.3: the host is the domain, or ends with a dot and the domain; never an address by a suffix
    private static boolean domainMatches(String host, String domain) {
        if (host.equals(domain)) {
            return true;
        }
        return host.endsWith("." + domain) && Origin.of("https://" + host) != null
                && !host.chars().allMatch(c -> Character.isDigit(c) || c == '.' || c == ':' || c == '[' || c == ']');
    }

    // RFC 6265 5.1.4
    private static boolean pathMatches(String requestPath, String cookiePath) {
        if (requestPath.equals(cookiePath)) {
            return true;
        }
        if (!requestPath.startsWith(cookiePath)) {
            return false;
        }
        return cookiePath.endsWith("/") || requestPath.charAt(cookiePath.length()) == '/';
    }

    // RFC 6265 5.1.4: the directory of the request's path
    private static String defaultPath(String path) {
        if (path == null || path.isEmpty() || !path.startsWith("/")) {
            return "/";
        }
        int last = path.lastIndexOf('/');
        return last == 0 ? "/" : path.substring(0, last);
    }

    private static String strip(String domain) {
        return domain.startsWith(".") ? domain.substring(1) : domain;
    }

    /**
     * Shows how many cookies, never a name or a value.
     *
     * @return the text
     */
    @Override
    public synchronized String toString() {
        return "LoginCookies[" + cookies.size() + "]";
    }

    // one cookie: its name and value, the domain it goes to (the host alone when hostOnly), its path, Secure, and
    // when it expires, or null for the run
    private record Cookie(String name, String value, String domain, boolean hostOnly, String path, boolean secure,
                          Instant expires) {
        @Override
        public String toString() {
            return "Cookie[" + domain + path + "]";
        }
    }
}
