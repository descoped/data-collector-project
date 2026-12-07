package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.http.Origin;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.value.Values;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where the credentials of a run may go: the origin of the source's URL, which its headers and its signer go to, and
 * the origins each login lists ({@code for}), which its headers go to beside the source's. A login's origins are
 * filled in from the specification's parameters when a request first needs them; one that is not an origin fails that
 * request, and every request that needs it, with a message that names the login and never the value.
 */
final class Origins {

    private final Origin source;
    private final Map<String, Login> logins = new LinkedHashMap<>();
    private final Values values;
    private final Map<String, Object> parameters;
    private final Map<String, Set<Origin>> filled = new ConcurrentHashMap<>();

    /**
     * The origins of a run.
     *
     * @param source     the URL of the source, filled in, or {@code null} when the specification has none; a URL
     *                   that is not an absolute {@code http} or {@code https} URL has no origin, and no request goes
     *                   to it
     * @param logins     the logins of the specification
     * @param values     what fills the origins of a login
     * @param parameters the values of the specification's parameters, which they read
     */
    Origins(String source, List<Login> logins, Values values, Map<String, Object> parameters) {
        this.source = Origin.of(source);
        logins.forEach(login -> this.logins.put(login.id(), login));
        this.values = values;
        this.parameters = parameters;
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
     * Whether the headers of a login may go to a URL: to the origin of the source's URL, or to one the login lists.
     *
     * @param login the id of the login
     * @param url   the URL, filled in
     * @return {@code true} when they may
     * @throws ExecutionException when an origin the login lists is not one
     */
    boolean forLogin(String login, String url) {
        if (toSource(url)) {
            return true;
        }
        Origin target = Origin.of(url);
        return target != null && origins(login).contains(target);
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
                    throw new ExecutionException("The origin " + (i + 1) + " the login " + id + " lists is not an"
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
