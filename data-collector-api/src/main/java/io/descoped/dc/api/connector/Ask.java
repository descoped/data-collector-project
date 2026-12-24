package io.descoped.dc.api.connector;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A request a walk asks dc to send ({@link WalkContext#send}): {@code GET}, {@code HEAD} or {@code POST}, a URL, the
 * headers of its own, and a body for a {@code POST}. A connector reads: it has no {@code PUT}, {@code PATCH} or
 * {@code DELETE}.
 * <p>
 * An ask is sent with the login of the connector's block, or with another login the block names in a slot of the kind
 * {@code login}, when it names that one ({@link #withLogin}).
 * <p>
 * An ask is a value: {@link #header} and {@link #withLogin} give a new ask and leave this one as it is. It is made with
 * its factories, so dc can add to it later without breaking a connector.
 */
public final class Ask {

    /**
     * {@code GET}.
     */
    public static final String GET = "GET";

    /**
     * {@code HEAD}.
     */
    public static final String HEAD = "HEAD";

    /**
     * {@code POST}.
     */
    public static final String POST = "POST";

    private final String method;
    private final String url;
    private final Map<String, List<String>> headers;
    private final byte[] body;
    private final String contentType;
    private final String login;

    private Ask(String method, String url, Map<String, List<String>> headers, byte[] body, String contentType,
                String login) {
        this.method = method;
        this.url = url;
        this.headers = headers;
        this.body = body;
        this.contentType = contentType;
        this.login = login;
    }

    /**
     * A {@code GET}.
     *
     * @param url a path after the source's URL ({@code /drives}), or an absolute URL
     * @return the ask
     * @throws NullPointerException     if the URL is {@code null}
     * @throws IllegalArgumentException if the URL is blank, or holds a space or a control character
     */
    public static Ask get(String url) {
        return new Ask(GET, url(url), Map.of(), null, null, null);
    }

    /**
     * A {@code HEAD}: the answer has the headers of a {@code GET} and no body.
     *
     * @param url a path after the source's URL, or an absolute URL
     * @return the ask
     * @throws NullPointerException     if the URL is {@code null}
     * @throws IllegalArgumentException if the URL is blank, or holds a space or a control character
     */
    public static Ask head(String url) {
        return new Ask(HEAD, url(url), Map.of(), null, null, null);
    }

    /**
     * A {@code POST} with a body.
     *
     * @param url         a path after the source's URL, or an absolute URL
     * @param body        the body, which the ask copies
     * @param contentType the body's {@code Content-Type}
     * @return the ask
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the URL is blank, or holds a space or a control character, or the content
     *                                  type is blank
     */
    public static Ask post(String url, byte[] body, String contentType) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(contentType, "contentType");
        if (contentType.isBlank() || hasControl(contentType)) {
            throw new IllegalArgumentException("The content type of an ask is blank, or contains a control character");
        }
        return new Ask(POST, url(url), Map.of(), body.clone(), contentType, null);
    }

    /**
     * This ask with a header more; a name given twice sends both values. The {@code Content-Type} is not a header of an
     * ask: a {@code POST}'s is the one {@link #post} gives with the body, and a {@code GET} has none.
     *
     * @param name  the header's name, an HTTP token, not {@code Content-Type}
     * @param value its value, with no control character
     * @return a new ask
     * @throws NullPointerException     if the name or the value is {@code null}
     * @throws IllegalArgumentException if the name is not a token or is {@code Content-Type}, or the value holds a
     *                                  control character
     */
    public Ask header(String name, String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        if (name.isEmpty() || !name.chars().allMatch(Ask::isTokenChar)) {
            throw new IllegalArgumentException("A header name of an ask is not an HTTP token");
        }
        if (name.equalsIgnoreCase("Content-Type")) {
            throw new IllegalArgumentException("The Content-Type of an ask is set by Ask.post with the body");
        }
        if (hasControl(value)) {
            throw new IllegalArgumentException("The value of the header " + name + " of an ask contains a control"
                    + " character");
        }
        Map<String, List<String>> more = new LinkedHashMap<>();
        headers.forEach((header, values) -> more.put(header, new ArrayList<>(values)));
        more.computeIfAbsent(name, _ -> new ArrayList<>()).add(value);
        Map<String, List<String>> copy = new LinkedHashMap<>();
        more.forEach((header, values) -> copy.put(header, List.copyOf(values)));
        return new Ask(method, url, Collections.unmodifiableMap(copy), body, contentType, login);
    }

    /**
     * This ask, sent with another login of the connector's block than its {@code auth} line's: one a slot of the kind
     * {@code login} names, by the name the text wrote there ({@code line.login(slot)}), never a name the walk makes
     * up. dc sends it with that login's session, renews that login alone on a {@code 401}, and sends it only to an
     * origin that login lists with {@code for}, never to the source's, whose credential is the block's login
     * ({@code connector.origin}); a login the block does not name is refused ({@code connector.login}). Naming the
     * {@code auth} line's login is as naming none. New since the first version of the plug-in API.
     *
     * @param login the name of the login, as the block wrote it
     * @return a new ask
     * @throws NullPointerException     if the login is {@code null}
     * @throws IllegalArgumentException if the login is blank
     */
    public Ask withLogin(String login) {
        Objects.requireNonNull(login, "login");
        if (login.isBlank()) {
            throw new IllegalArgumentException("The login of an ask is blank");
        }
        return new Ask(method, url, headers, body, contentType, login);
    }

    /**
     * The method: {@link #GET}, {@link #HEAD} or {@link #POST}.
     *
     * @return the method
     */
    public String method() {
        return method;
    }

    /**
     * The URL, as given: a path or an absolute URL.
     *
     * @return the URL
     */
    public String url() {
        return url;
    }

    /**
     * The ask's own headers, the values by name, in the order given.
     *
     * @return the headers
     */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /**
     * A copy of the body of a {@code POST}.
     *
     * @return the body, or {@code null} for a {@code GET} or a {@code HEAD}
     */
    public byte[] body() {
        return body == null ? null : body.clone();
    }

    /**
     * The {@code Content-Type} of the body.
     *
     * @return the content type, or {@code null} for a {@code GET} or a {@code HEAD}
     */
    public String contentType() {
        return contentType;
    }

    /**
     * The login the ask is sent with, when it names one ({@link #withLogin}). New since the first version of the
     * plug-in API.
     *
     * @return the name of the login, or {@code null} for the login of the connector's block
     */
    public String login() {
        return login;
    }

    /**
     * The method and the path of the URL, without its query or a value of a header: the query of a link may hold a
     * token of the source.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        String path = url;
        try {
            URI uri = URI.create(url);
            path = uri.getRawPath() == null ? "" : uri.getRawPath();
        } catch (IllegalArgumentException _) {
            int query = url.indexOf('?');
            path = query < 0 ? url : url.substring(0, query);
        }
        return "Ask[" + method + " " + path + (url.contains("?") ? "?..." : "") + ", headers=" + headers.keySet()
                + (body == null ? "" : ", body of " + body.length + " bytes") + (login == null ? "" : ", login=" + login)
                + "]";
    }

    /**
     * Whether another ask has the same method, URL, headers, body and login.
     *
     * @param other the other
     * @return whether it is the same
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof Ask that && method.equals(that.method) && url.equals(that.url)
                && headers.equals(that.headers) && Arrays.equals(body, that.body)
                && Objects.equals(contentType, that.contentType) && Objects.equals(login, that.login);
    }

    /**
     * The hash of the method, the URL, the headers and the login.
     *
     * @return the hash
     */
    @Override
    public int hashCode() {
        return Objects.hash(method, url, headers, login);
    }

    private static String url(String url) {
        Objects.requireNonNull(url, "url");
        if (url.isBlank() || url.chars().anyMatch(c -> c <= ' ' || c == 0x7f)) {
            throw new IllegalArgumentException("The URL of an ask is blank, or contains a space or a control "
                    + "character");
        }
        return url;
    }

    private static boolean hasControl(String text) {
        return text.chars().anyMatch(c -> c < ' ' && c != '\t' || c == 0x7f);
    }

    // RFC 9110 5.6.2: tchar
    private static boolean isTokenChar(int c) {
        return c > ' ' && c < 0x7f && "\"(),/:;<=>?@[\\]{}".indexOf(c) < 0;
    }
}
