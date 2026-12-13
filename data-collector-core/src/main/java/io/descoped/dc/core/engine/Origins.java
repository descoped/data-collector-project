package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.plan.Origin;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.Values;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where the credentials of a run may go: the origin of the source's URL, which its headers and its signer go to, and
 * the origins each login lists ({@code for}), which its headers go to beside the source's. A login a connector's
 * slot names beside its block's own goes only to the origins it lists, never to the source's, whose credential is the
 * block's login ({@link #ofItsOwnOnly}). A login's origins are
 * filled in from the specification's parameters when a request first needs them; one that is not an origin fails that
 * request, and every request that needs it, with a message that names the login and never the value.
 * <p>
 * The hosts the text names ({@link #named}) are the author's choice, which the address guard lets a request reach on
 * any address but a metadata service's: the host of the source's URL, those of its {@code limits for} blocks, those a
 * login lists, an {@code oauth} login's issuer's, and the host of each URL of a request the text writes before its
 * first placeholder ({@link #written}). A host a value, a setting or a call fills in is the source's data, not the
 * text's: the guard checks it fully, on every hop.
 */
public final class Origins {

    private final Origin source;
    private final Map<String, Login> logins = new LinkedHashMap<>();
    private final Values values;
    private final Map<String, Object> parameters;
    private final Map<String, Set<Origin>> filled = new ConcurrentHashMap<>();
    // the hosts of the source's limits for blocks, filled in, and those the URLs of the requests write in full
    private final Set<String> limited;
    private final Set<String> written;
    // the host of each oauth login's issuer, filled in once; empty when it cannot be
    private final Map<String, String> issuers = new ConcurrentHashMap<>();
    // the logins whose session goes only to the origins they list, not to the source's
    private final Set<String> ownOnly;

    /**
     * The origins of a run.
     *
     * @param source     the URL of the source, filled in, or {@code null} when the specification has none; a URL
     *                   that is not an absolute {@code http} or {@code https} URL has no origin, and no request goes
     *                   to it
     * @param logins     the logins of the specification
     * @param values     what fills the origins of a login
     * @param parameters the values of the specification's parameters, which they read
     * @param limited    the hosts of the source's {@code limits for} blocks, filled in, in lower case
     * @param written    the hosts the URLs of the requests write in full ({@link #written}), in lower case
     * @param ownOnly    the logins whose session goes only to the origins they list ({@link #ofItsOwnOnly})
     */
    public Origins(String source, List<Login> logins, Values values, Map<String, Object> parameters,
                   Set<String> limited, Set<String> written, Set<String> ownOnly) {
        this.source = Origin.of(source);
        logins.forEach(login -> this.logins.put(login.id(), login));
        this.values = values;
        this.parameters = parameters;
        this.limited = Set.copyOf(limited);
        this.written = Set.copyOf(written);
        this.ownOnly = Set.copyOf(ownOnly);
    }

    /**
     * The logins whose session goes only to the origins they list, never to the source's: those a connector's slots
     * of the kind {@code login} name, other than its block's own, whose credential is not the source's.
     *
     * @param model the specification
     * @return the ids of the logins
     */
    public static Set<String> ofItsOwnOnly(Specification model) {
        Set<String> ownOnly = new LinkedHashSet<>();
        for (Function function : model.functions().values()) {
            if (function instanceof Connector connector) {
                for (String login : connector.logins()) {
                    if (!login.equals(connector.login())) {
                        ownOnly.add(login);
                    }
                }
            }
        }
        return ownOnly;
    }

    /**
     * Whether a login's session may go to the origin of the source's URL: every login's but those that go only to the
     * origins they list.
     *
     * @param login the id of the login
     * @return {@code true} when it may
     */
    boolean sourceTakes(String login) {
        return source != null && !ownOnly.contains(login);
    }

    /**
     * The hosts the URLs of a specification's requests write in full, in lower case: of each request function, each
     * feed and its start, each request of a journey by requests and each request of a login, the host of a URL whose
     * scheme and host come before its first
     * placeholder. A URL that starts with {@code /} goes to the source, whose host is named apart; a URL whose host a
     * value, a setting or a call gives names none.
     *
     * @param model the specification
     * @return the hosts
     */
    public static Set<String> written(Specification model) {
        List<Value> urls = new ArrayList<>();
        for (Function function : model.functions().values()) {
            switch (function) {
                case Request request -> urls.add(request.url());
                case Feed feed -> {
                    urls.add(feed.url());
                    if (feed.start().isRequest()) {
                        urls.add(feed.start().url());
                    }
                }
                case Crawl crawl -> {
                    urls.add(crawl.url());
                    crawl.within().forEach(within -> urls.add(within.prefix()));
                }
                // a journey by requests sends each of its requests
                case Journey journey when journey.walk() instanceof ByRequests requests ->
                        requests.requests().stream().map(JourneyRequest::url).forEach(urls::add);
                case Journey _ -> {
                    // dc sends no request to the URLs of a journey in a browser: the browser opens them, where the
                    // operator allows
                }
                case Connector _ -> {
                    // a host in a connector's value is not a host the text writes: it never opens the address guard
                }
            }
        }
        for (Login login : model.logins()) {
            if (login instanceof RequestLogin requests) {
                requests.requests().stream().map(LoginRequest::url).forEach(urls::add);
            }
        }
        Set<String> hosts = new HashSet<>();
        for (Value url : urls) {
            String host = writtenHost(url);
            if (host != null) {
                hosts.add(host);
            }
        }
        return hosts;
    }

    // the host a URL writes before its first placeholder, in lower case, or null
    private static String writtenHost(Value url) {
        String text = switch (url) {
            case Template(String written) -> written;
            case Literal(String literal) -> literal;
            default -> null;
        };
        if (text == null) {
            return null;
        }
        int placeholder = text.indexOf("${");
        if (placeholder < 0) {
            return host(text);
        }
        String known = text.substring(0, placeholder);
        int authority = known.indexOf("://");
        if (authority < 0) {
            return null;
        }
        for (int i = authority + "://".length(); i < known.length(); i++) {
            char c = known.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                return host(known.substring(0, i));
            }
        }
        return null;
    }

    /**
     * Whether two URLs go to one origin.
     *
     * @param url   a URL, filled in
     * @param other another
     * @return {@code true} when both have an origin, and it is the same
     */
    public static boolean sameOrigin(String url, String other) {
        Origin origin = Origin.of(url);
        return origin != null && origin.equals(Origin.of(other));
    }

    /**
     * A URL by its origin alone, as dc stores and shows a URL that may hold what is not its to give: the origin
     * followed by {@code /****}, or {@code ****} for a URL that has none. A redirect to another origin (a pre-signed
     * download: a signature in its path or its query, which works as a credential while it lasts) is given so.
     *
     * @param url a URL
     * @return its origin and a mask
     */
    public static String originAlone(String url) {
        Origin origin = Origin.of(url);
        return origin == null ? Masking.MASK : origin + "/" + Masking.MASK;
    }

    /**
     * Whether the text names the host of a URL: the host of the source's URL, of a {@code limits for} block, of a
     * request's URL written in full up to its host ({@link #written}), of an origin a login lists, or of an
     * {@code oauth} login's issuer. A login's origin or issuer that cannot be filled in names nothing here.
     *
     * @param url the URL, filled in
     * @return {@code true} when it does
     */
    public boolean named(String url) {
        String host = host(url);
        if (host == null) {
            return false;
        }
        if (source != null && source.host().equals(host) || limited.contains(host) || written.contains(host)) {
            return true;
        }
        for (Login login : logins.values()) {
            try {
                if (origins(login.id()).stream().anyMatch(origin -> origin.host().equals(host))) {
                    return true;
                }
            } catch (RunFailedException _) {
                // an origin that is not one names no host
            }
            if (login instanceof OAuthLogin oauth && host.equals(issuers.computeIfAbsent(oauth.id(),
                    _ -> issuerHost(oauth)))) {
                return true;
            }
        }
        return false;
    }

    // the host of an oauth login's issuer, filled in, or empty when it cannot be
    private String issuerHost(OAuthLogin login) {
        try {
            String host = host(values.fillPublic(login.issuer(), parameters, "the issuer of the login " + login.id()));
            return host == null ? "" : host;
        } catch (RuntimeException _) {
            return "";
        }
    }

    // the host of a URL in lower case, or null
    private static String host(String url) {
        try {
            String host = url == null ? null : URI.create(url).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    /**
     * Whether a URL goes to the origin of the source's URL.
     *
     * @param url the URL, filled in
     * @return {@code true} when it does
     */
    boolean toSource(String url) {
        return source != null && source.equals(Origin.of(url));
    }

    /**
     * Whether the headers of a login may go to a URL: to the origin of the source's URL, unless the login goes only to
     * its own ({@link #ofItsOwnOnly}), or to one the login lists.
     *
     * @param login the id of the login
     * @param url   the URL, filled in
     * @return {@code true} when they may
     * @throws RunFailedException when an origin the login lists is not one
     */
    public boolean forLogin(String login, String url) {
        if (toSource(url) && !ownOnly.contains(login)) {
            return true;
        }
        Origin target = Origin.of(url);
        return target != null && origins(login).contains(target);
    }

    /**
     * The origins the headers and the cookies of a login may go to: the origin of the source's URL, unless the login
     * goes only to its own, then those the login lists.
     *
     * @param login the id of the login
     * @return the origins, as URLs
     * @throws RunFailedException when an origin the login lists is not one
     */
    public List<URI> ofLogin(String login) {
        Set<Origin> all = new LinkedHashSet<>();
        if (sourceTakes(login)) {
            all.add(source);
        }
        all.addAll(origins(login));
        return all.stream().map(origin -> URI.create(origin.toString())).toList();
    }

    // the origins a login lists, filled in once
    private Set<Origin> origins(String id) {
        Set<Origin> known = filled.get(id);
        if (known != null) {
            return known;
        }
        Login login = logins.get(id);
        Set<Origin> origins = new LinkedHashSet<>();
        if (login != null) {
            for (int i = 0; i < login.origins().size(); i++) {
                Value value = login.origins().get(i);
                String origin = values.fillPublic(value, parameters, "the origin " + (i + 1) + " of the login " + id);
                if (!Origin.isOrigin(origin)) {
                    throw new RunFailedException("The origin " + (i + 1) + " the login " + id + " lists is not an"
                            + " origin: http:// or https://, a host and an optional port, with no path, query or"
                            + " fragment");
                }
                origins.add(Origin.of(origin));
            }
        }
        Set<Origin> kept = Set.copyOf(origins);
        filled.put(id, kept);
        return kept;
    }
}
